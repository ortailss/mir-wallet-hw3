package main

import (
	_ "embed"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"net"
	"net/http"
	"os/exec"
	"runtime"
	"strings"
	"sync"
	"time"
)

const (
	githubLatestAPI = "https://api.github.com/repos/ortailss/mir-wallet-hw3/releases/latest"
	mirPayPhoneURL  = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
	mirPayWearURL   = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"
)

//go:embed ui.html
var uiHTML string

type installReq struct {
	Mode           string `json:"mode"`
	Addr           string `json:"addr"`
	InstallWallet  bool   `json:"installWallet"`
	InstallMirPay  bool   `json:"installMirPay"`
	ConfigurePerms bool   `json:"configurePerms"`
	WearBatteryFix bool   `json:"wearBatteryFix"`
}

type jobState struct {
	mu      sync.Mutex
	running bool
	logs    []string
}

var state = &jobState{}

func (s *jobState) reset() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.running {
		return false
	}
	s.running = true
	s.logs = nil
	return true
}

func (s *jobState) logf(format string, args ...any) {
	line := fmt.Sprintf("[%s] %s", time.Now().Format("15:04:05"), fmt.Sprintf(format, args...))
	fmt.Println(line)
	s.mu.Lock()
	s.logs = append(s.logs, line)
	s.mu.Unlock()
}

func (s *jobState) finish() {
	s.mu.Lock()
	s.running = false
	s.mu.Unlock()
}

func main() {
	listenAddr := flag.String("listen", "0.0.0.0:8765", "HTTP listen address")
	noBrowser := flag.Bool("no-browser", false, "Do not auto-open browser")
	flag.Parse()

	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = io.WriteString(w, uiHTML)
	})
	mux.HandleFunc("/api/scan", func(w http.ResponseWriter, r *http.Request) {
		found := scanLocalADB()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"found": found})
	})
	mux.HandleFunc("/api/status", func(w http.ResponseWriter, r *http.Request) {
		state.mu.Lock()
		resp := map[string]any{
			"running": state.running,
			"logs":    append([]string(nil), state.logs...),
		}
		state.mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(resp)
	})
	mux.HandleFunc("/api/install", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "POST only", http.StatusMethodNotAllowed)
			return
		}
		var req installReq
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		if strings.TrimSpace(req.Addr) == "" {
			http.Error(w, "Укажите IP часов", http.StatusBadRequest)
			return
		}
		if !state.reset() {
			http.Error(w, "Установка уже выполняется", http.StatusConflict)
			return
		}
		go runInstall(req)
		w.WriteHeader(http.StatusAccepted)
	})

	url := "http://127.0.0.1:8765"
	fmt.Println("===================================================")
	fmt.Println("  Mir Pay Watch Installer запущен!")
	fmt.Println("  Откройте в браузере:", url)
	if lan := localIP(); lan != "" {
		fmt.Printf("  С телефона / iPhone в том же Wi-Fi: http://%s:8765\n", lan)
	}
	fmt.Println("===================================================")

	if !*noBrowser {
		go func() {
			time.Sleep(400 * time.Millisecond)
			openBrowser(url)
		}()
	}

	if err := http.ListenAndServe(*listenAddr, mux); err != nil {
		fmt.Println("Ошибка запуска сервера:", err)
	}
}

func runInstall(req installReq) {
	defer state.finish()

	state.logf("Подключение к часам %s...", req.Addr)
	adb, err := DialADB(req.Addr, func(msg string) { state.logf("%s", msg) })
	if err != nil {
		state.logf("ОШИБКА: %v", err)
		return
	}
	defer adb.Close()

	model, _ := adb.Shell("getprop ro.product.model")
	sdk, _ := adb.Shell("getprop ro.build.version.sdk")
	state.logf("Подключено! Модель: %s (Android SDK %s)", strings.TrimSpace(model), strings.TrimSpace(sdk))

	if req.Mode == "wearos" {
		runWearOS(adb, req)
	} else {
		runHuawei(adb, req)
	}
}

func runHuawei(adb *ADBClient, req installReq) {
	installAPK := func(label, url, remotePath string) error {
		state.logf("Скачивание %s...", label)
		data, err := downloadBytes(url, func(pct int) {
			state.logf("Скачивание %s: %d%%", label, pct)
		})
		if err != nil {
			return err
		}
		state.logf("Отправка %s на часы (%d КБ)...", label, len(data)/1024)
		if err := adb.Push(remotePath, data, func(pct int) {
			if pct%25 == 0 {
				state.logf("Загрузка на часы (%s): %d%%", label, pct)
			}
		}); err != nil {
			return err
		}
		state.logf("Установка %s...", label)
		out, err := adb.Shell("pm install -r -t " + remotePath)
		if err != nil || !strings.Contains(out, "Success") {
			state.logf("HarmonyOS заблокировал стандартную установку (%s), временно отключаем packageinstaller...", out)
			_, _ = adb.Shell("pm disable-user --user 0 com.android.packageinstaller")
			out, err = adb.Shell("pm install -r -t " + remotePath)
			_, _ = adb.Shell("pm enable com.android.packageinstaller")
		}
		_, _ = adb.Shell("rm -f " + remotePath)
		if err != nil || !strings.Contains(out, "Success") {
			return fmt.Errorf("ошибка установки %s: %s %v", label, out, err)
		}
		state.logf("✓ %s установлен!", label)
		return nil
	}

	if req.InstallWallet {
		walletURL, ver, err := fetchLatestWalletAPK()
		if err != nil {
			state.logf("ОШИБКА поиска M-Кошелёк на GitHub: %v", err)
			return
		}
		if err := installAPK("M-Кошелёк "+ver, walletURL, "/data/local/tmp/mirwallet.apk"); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.InstallMirPay {
		if err := installAPK("Mir Pay (НСПК)", mirPayPhoneURL, "/data/local/tmp/mirpay.apk"); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.ConfigurePerms {
		state.logf("Настройка системных прав, DPI, NFC и защиты от вылетов...")
		cmds := []string{
			"pm enable com.android.packageinstaller",
			"pm enable com.huawei.hwid",
			"pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS",
			"settings put global hidden_api_policy 1",
			"appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow",
			"dumpsys deviceidle whitelist +ru.nspk.mirpay",
			"pm revoke ru.nspk.mirpay android.permission.CAMERA",
			"appops set ru.nspk.mirpay CAMERA deny",
		}
		for _, c := range cmds {
			_, _ = adb.Shell(c)
		}

		// Find Mir Pay HCE service and set as default NFC payment service
		out, _ := adb.Shell("dumpsys nfc | grep -oE 'ru\\.nspk\\.mirpay/[^ }]+' | head -n 1")
		hce := strings.TrimSpace(out)
		if hce != "" {
			_, _ = adb.Shell("settings put secure nfc_payment_default_component " + hce)
			_, _ = adb.Shell("settings put secure nfc_payment_foreground 0")
			state.logf("✓ Основной NFC-сервис назначен: %s", hce)
		} else {
			state.logf("ℹ Назначьте Mir Pay основным NFC в настройках «M-Кошелёк» на часах.")
		}
	}

	state.logf("===================================================")
	state.logf("ГОТОВО! Откройте «M-Кошелёк» на часах, назначьте его на нижнюю кнопку и добавьте карту через «Mir Pay в 160 DPI».")
}

func runWearOS(adb *ADBClient, req installReq) {
	if req.InstallMirPay {
		state.logf("Скачивание официального Mir Pay Watch (Wear OS)...")
		data, err := downloadBytes(mirPayWearURL, func(pct int) {
			if pct%10 == 0 {
				state.logf("Скачивание Mir Pay Watch: %d%%", pct)
			}
		})
		if err != nil {
			state.logf("ОШИБКА скачивания: %v", err)
			return
		}
		remotePath := "/data/local/tmp/mirpay_wear.apk"
		state.logf("Отправка на часы (%d КБ)...", len(data)/1024)
		if err := adb.Push(remotePath, data, func(pct int) {
			if pct%25 == 0 {
				state.logf("Загрузка на часы: %d%%", pct)
			}
		}); err != nil {
			state.logf("ОШИБКА загрузки: %v", err)
			return
		}
		state.logf("Установка Mir Pay Watch...")
		out, err := adb.Shell("pm install -r -t " + remotePath)
		_, _ = adb.Shell("rm -f " + remotePath)
		if err != nil || !strings.Contains(out, "Success") {
			state.logf("ОШИБКА установки: %s %v", out, err)
			return
		}
		state.logf("✓ Mir Pay Watch установлен!")
	}

	if req.WearBatteryFix {
		_, _ = adb.Shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore")
		state.logf("✓ Применён фикс экономии батареи (RUN_ANY_IN_BACKGROUND ignore)")
	}

	state.logf("ГОТОВО! Откройте Mir Pay на часах Wear OS и привяжите карту.")
}

func fetchLatestWalletAPK() (string, string, error) {
	client := &http.Client{Timeout: 15 * time.Second}
	req, _ := http.NewRequest("GET", githubLatestAPI, nil)
	req.Header.Set("User-Agent", "MirWalletInstaller/1.2")
	resp, err := client.Do(req)
	if err != nil {
		return "", "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return "", "", fmt.Errorf("GitHub HTTP %d", resp.StatusCode)
	}
	var rel struct {
		TagName string `json:"tag_name"`
		Assets  []struct {
			Name string `json:"name"`
			URL  string `json:"browser_download_url"`
		} `json:"assets"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&rel); err != nil {
		return "", "", err
	}
	for _, a := range rel.Assets {
		if a.Name == "MirWalletHW3.apk" {
			return a.URL, rel.TagName, nil
		}
	}
	return "", "", fmt.Errorf("файл MirWalletHW3.apk не найден в релизе %s", rel.TagName)
}

func downloadBytes(url string, progressFn func(int)) ([]byte, error) {
	client := &http.Client{Timeout: 5 * time.Minute}
	req, _ := http.NewRequest("GET", url, nil)
	req.Header.Set("User-Agent", "MirWalletInstaller/1.2")
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	total := resp.ContentLength
	var out []byte
	buf := make([]byte, 32768)
	lastPct := -1
	for {
		n, err := resp.Body.Read(buf)
		if n > 0 {
			out = append(out, buf[:n]...)
			if progressFn != nil && total > 0 {
				pct := int(int64(len(out)) * 100 / total)
				if pct != lastPct && (pct%10 == 0 || pct == 100) {
					lastPct = pct
					progressFn(pct)
				}
			}
		}
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, err
		}
	}
	return out, nil
}

func isRealADB(addr string) bool {
	c, err := net.DialTimeout("tcp", addr, 350*time.Millisecond)
	if err != nil {
		return false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(450 * time.Millisecond))
	// Send minimal ADB CNXN header; real adbd replies with CNXN or AUTH
	payload := []byte("host::\x00")
	var hdr [24]byte
	hdr[0], hdr[1], hdr[2], hdr[3] = 'C', 'N', 'X', 'N'
	hdr[7] = 0x01 // version 0x01000000 LE
	hdr[9] = 0x10 // maxdata 4096 LE
	hdr[12] = byte(len(payload))
	var sum uint32
	for _, b := range payload {
		sum += uint32(b)
	}
	hdr[16], hdr[17], hdr[18], hdr[19] = byte(sum), byte(sum>>8), byte(sum>>16), byte(sum>>24)
	hdr[20], hdr[21], hdr[22], hdr[23] = ^byte('C'), ^byte('N'), ^byte('X'), ^byte('N')
	if _, err := c.Write(hdr[:]); err != nil {
		return false
	}
	if _, err := c.Write(payload); err != nil {
		return false
	}
	var resp [4]byte
	if _, err := io.ReadFull(c, resp[:]); err != nil {
		return false
	}
	tag := string(resp[:])
	return tag == "CNXN" || tag == "AUTH"
}

func scanLocalADB() []string {
	prefixes := localSubnets()
	if len(prefixes) == 0 {
		return []string{}
	}
	var (
		mu    sync.Mutex
		wg    sync.WaitGroup
		sem   = make(chan struct{}, 64)
		seen  = map[string]bool{}
		found []string
	)
	for _, pfx := range prefixes {
		for host := 1; host <= 254; host++ {
			ip := fmt.Sprintf("%s.%d", pfx, host)
			if seen[ip] {
				continue
			}
			seen[ip] = true
			wg.Add(1)
			go func(target string) {
				defer wg.Done()
				sem <- struct{}{}
				defer func() { <-sem }()
				addr := target + ":5555"
				if isRealADB(addr) {
					mu.Lock()
					found = append(found, addr)
					mu.Unlock()
				}
			}(ip)
		}
	}
	wg.Wait()
	if found == nil {
		return []string{}
	}
	return found
}

func isPrivateLAN(v4 net.IP) bool {
	if v4[0] == 192 && v4[1] == 168 {
		return true
	}
	if v4[0] == 10 {
		return true
	}
	if v4[0] == 172 && v4[1] >= 16 && v4[1] <= 31 {
		return true
	}
	return false
}

func isVirtualIface(name string) bool {
	n := strings.ToLower(name)
	for _, p := range []string{"tun", "utun", "tap", "wg", "tailscale", "docker", "br-", "veth", "virbr", "clash", "mihomo", "sing", "ppp", "zt", "lo"} {
		if strings.HasPrefix(n, p) || strings.Contains(n, "clash") || strings.Contains(n, "vpn") {
			return true
		}
	}
	return false
}

func localSubnets() []string {
	seen := map[string]bool{}
	var out []string
	addIP := func(ip net.IP) {
		v4 := ip.To4()
		if v4 == nil || !isPrivateLAN(v4) {
			return
		}
		pfx := fmt.Sprintf("%d.%d.%d", v4[0], v4[1], v4[2])
		if !seen[pfx] {
			seen[pfx] = true
			out = append(out, pfx)
		}
	}
	if ifaces, err := net.Interfaces(); err == nil {
		for _, iface := range ifaces {
			if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 || isVirtualIface(iface.Name) {
				continue
			}
			if addrs, err := iface.Addrs(); err == nil {
				for _, a := range addrs {
					if ipNet, ok := a.(*net.IPNet); ok {
						addIP(ipNet.IP)
					}
				}
			}
		}
	}
	if len(out) == 0 {
		if lan := localIP(); lan != "" {
			if ip := net.ParseIP(lan); ip != nil {
				addIP(ip)
			}
		}
	}
	return out
}

func localIP() string {
	conn, err := net.Dial("udp", "8.8.8.8:80")
	if err != nil {
		return ""
	}
	defer conn.Close()
	return conn.LocalAddr().(*net.UDPAddr).IP.String()
}

func openBrowser(url string) {
	var cmd *exec.Cmd
	switch runtime.GOOS {
	case "windows":
		cmd = exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	case "darwin":
		cmd = exec.Command("open", url)
	default:
		cmd = exec.Command("xdg-open", url)
	}
	_ = cmd.Start()
}
