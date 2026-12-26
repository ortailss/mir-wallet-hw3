package main

import (
	"bufio"
	"crypto/rand"
	"crypto/subtle"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"regexp"
	"runtime"
	"strings"
	"sync"
	"time"
)

const (
	githubLatestAPI = "https://api.github.com/repos/ortailss/mir-wallet-hw3/releases/latest"
	mirPayPhoneURL  = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
	mirPayWearURL   = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"
	maxAPKBytes     = 200 * 1024 * 1024
)

var hcePattern = regexp.MustCompile(`ru\.nspk\.mirpay/[A-Za-z0-9._$]+`)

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

var state = &jobState{logs: []string{}}

func (s *jobState) reset() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.running {
		return false
	}
	s.running = true
	s.logs = []string{}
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

func randomToken() string {
	b := make([]byte, 24)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func isAllowedHost(host string, boundPort string, lan bool) bool {
	h := strings.ToLower(strings.TrimSpace(host))
	if h == "127.0.0.1:"+boundPort || h == "localhost:"+boundPort {
		return true
	}
	if lan {
		if ip := net.ParseIP(strings.Split(h, ":")[0]); ip != nil && ip.To4() != nil && isPrivateLAN(ip.To4()) {
			return true
		}
	}
	return false
}

func main() {
	lanMode := flag.Bool("lan", false, "Allow access from LAN devices")
	listenAddr := flag.String("listen", "", "Override HTTP listen address (default 127.0.0.1:0)")
	noBrowser := flag.Bool("no-browser", false, "Do not auto-open browser")
	flag.Parse()

	bind := *listenAddr
	if bind == "" {
		if *lanMode {
			bind = "0.0.0.0:8765"
		} else {
			bind = "127.0.0.1:0"
		}
	}

	ln, err := net.Listen("tcp", bind)
	if err != nil {
		fmt.Println("Ошибка запуска локального сервера:", err)
		pauseWindows()
		os.Exit(1)
	}
	_, port, _ := net.SplitHostPort(ln.Addr().String())
	token := randomToken()

	checkAPI := func(w http.ResponseWriter, r *http.Request) bool {
		if !isAllowedHost(r.Host, port, *lanMode) {
			http.Error(w, "Forbidden host", http.StatusForbidden)
			return false
		}
		if sfs := r.Header.Get("Sec-Fetch-Site"); sfs != "" && sfs != "same-origin" && sfs != "none" {
			http.Error(w, "Cross-site request blocked", http.StatusForbidden)
			return false
		}
		got := r.Header.Get("X-Installer-Token")
		if subtle.ConstantTimeCompare([]byte(got), []byte(token)) != 1 {
			http.Error(w, "Invalid session token", http.StatusForbidden)
			return false
		}
		return true
	}

	setSecurityHeaders := func(w http.ResponseWriter) {
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'")
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if !isAllowedHost(r.Host, port, *lanMode) {
			http.Error(w, "Forbidden host", http.StatusForbidden)
			return
		}
		setSecurityHeaders(w)
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = io.WriteString(w, uiHTML)
	})
	mux.HandleFunc("/api/scan", func(w http.ResponseWriter, r *http.Request) {
		if !checkAPI(w, r) {
			return
		}
		setSecurityHeaders(w)
		found := scanLocalADB()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"found": found})
	})
	mux.HandleFunc("/api/status", func(w http.ResponseWriter, r *http.Request) {
		if !checkAPI(w, r) {
			return
		}
		setSecurityHeaders(w)
		state.mu.Lock()
		logs := append([]string{}, state.logs...)
		running := state.running
		state.mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{
			"running": running,
			"logs":    logs,
		})
	})
	mux.HandleFunc("/api/install", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "POST only", http.StatusMethodNotAllowed)
			return
		}
		if !checkAPI(w, r) {
			return
		}
		if !strings.HasPrefix(strings.ToLower(r.Header.Get("Content-Type")), "application/json") {
			http.Error(w, "JSON required", http.StatusUnsupportedMediaType)
			return
		}
		r.Body = http.MaxBytesReader(w, r.Body, 4096)
		var req installReq
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		if _, err := validatePrivateTarget(req.Addr); err != nil {
			http.Error(w, err.Error(), http.StatusBadRequest)
			return
		}
		if !state.reset() {
			http.Error(w, "Установка уже выполняется", http.StatusConflict)
			return
		}
		go runInstall(req)
		w.WriteHeader(http.StatusAccepted)
	})

	openURL := fmt.Sprintf("http://127.0.0.1:%s/?token=%s", port, token)
	fmt.Println("===================================================")
	fmt.Println("  M-Кошелёк Installer запущен!")
	fmt.Println("  Откройте в браузере:", openURL)
	fmt.Println("===================================================")

	if !*noBrowser {
		go func() {
			time.Sleep(350 * time.Millisecond)
			openBrowser(openURL)
		}()
	}

	srv := &http.Server{
		Handler:           mux,
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       60 * time.Second,
	}
	if err := srv.Serve(ln); err != nil {
		fmt.Println("Ошибка сервера:", err)
		pauseWindows()
	}
}

func pauseWindows() {
	if runtime.GOOS == "windows" {
		fmt.Print("Нажмите Enter для выхода...")
		_, _ = bufio.NewReader(os.Stdin).ReadString('\n')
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

func streamInstallAPK(adb *ADBClient, label, apkURL, remotePath string, huaweiWorkaround bool) error {
	state.logf("Скачивание и передача %s на часы...", label)
	resp, err := secureHTTPGet(apkURL, 5*time.Minute)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	if err := adb.PushStream(remotePath, resp.Body, resp.ContentLength, maxAPKBytes, func(loaded, total int64) {
		if total > 0 {
			state.logf("Передача %s: %d%%", label, loaded*100/total)
		} else {
			state.logf("Передача %s: %.1f МБ", label, float64(loaded)/(1024*1024))
		}
	}); err != nil {
		return err
	}

	state.logf("Установка %s...", label)
	out, err := adb.Shell("pm install -r '" + remotePath + "'")
	if huaweiWorkaround && (err != nil || !strings.Contains(out, "Success")) {
		state.logf("Обход блокировки packageinstaller...")
		func() {
			_, _ = adb.Shell("pm disable-user --user 0 com.android.packageinstaller")
			defer func() {
				_, _ = adb.Shell("pm enable com.android.packageinstaller")
			}()
			out, err = adb.Shell("pm install -r '" + remotePath + "'")
		}()
	}
	_, _ = adb.Shell("rm -f '" + remotePath + "'")
	if err != nil || !strings.Contains(out, "Success") {
		return fmt.Errorf("ошибка установки %s: %s %v", label, out, err)
	}
	state.logf("✓ %s установлен!", label)
	return nil
}

func runHuawei(adb *ADBClient, req installReq) {
	if req.InstallWallet {
		walletURL, ver, err := fetchLatestWalletAPK()
		if err != nil {
			state.logf("ОШИБКА поиска M-Кошелёк на GitHub: %v", err)
			return
		}
		if err := streamInstallAPK(adb, "M-Кошелёк "+ver, walletURL, "/data/local/tmp/mirwallet.apk", true); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.InstallMirPay {
		if err := streamInstallAPK(adb, "Mir Pay (НСПК)", mirPayPhoneURL, "/data/local/tmp/mirpay.apk", true); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.ConfigurePerms {
		state.logf("Настройка системных прав, DPI, NFC и отключение камеры Mir Pay...")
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
			if out, err := adb.Shell(c); err != nil || strings.Contains(out, "Exception") {
				state.logf("Предупреждение (%s): %s %v", c, out, err)
			}
		}

		// Parse dumpsys nfc on host side with strict regex (no shell pipes / injection)
		nfcDump, _ := adb.Shell("dumpsys nfc")
		hce := hcePattern.FindString(nfcDump)
		if hce != "" {
			_, _ = adb.Shell("settings put secure nfc_payment_default_component '" + hce + "'")
			_, _ = adb.Shell("settings put secure nfc_payment_foreground 0")
			state.logf("✓ Основной NFC-сервис назначен: %s", hce)
		} else {
			state.logf("ℹ Назначьте Mir Pay основным NFC в настройках «M-Кошелёк» на часах.")
		}
	}

	state.logf("===================================================")
	state.logf("ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту.")
	state.logf("Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах.")
}

func runWearOS(adb *ADBClient, req installReq) {
	if req.InstallMirPay {
		if err := streamInstallAPK(adb, "Mir Pay для часов (Wear OS)", mirPayWearURL, "/data/local/tmp/mirpay_wear.apk", false); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.WearBatteryFix {
		_, _ = adb.Shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore")
		state.logf("✓ Применён фикс экономии батареи (RUN_ANY_IN_BACKGROUND ignore)")
	}

	state.logf("ГОТОВО! Откройте Mir Pay на часах и выключите «Отладку по Wi-Fi».")
}

func isAllowedRemoteURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil || !strings.EqualFold(u.Scheme, "https") {
		return false
	}
	host := strings.ToLower(u.Hostname())
	switch host {
	case "api.github.com", "github.com", "objects.githubusercontent.com",
		"release-assets.githubusercontent.com", "usi3nwfnm7.a.trbcdn.net":
		return true
	}
	return false
}

func secureHTTPGet(rawURL string, timeout time.Duration) (*http.Response, error) {
	if !isAllowedRemoteURL(rawURL) {
		return nil, fmt.Errorf("запрещённый URL: %s", rawURL)
	}
	client := &http.Client{
		Timeout: timeout,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) >= 5 {
				return errors.New("слишком много редиректов")
			}
			if !isAllowedRemoteURL(req.URL.String()) {
				return fmt.Errorf("запрещённый редирект на %s", req.URL.String())
			}
			return nil
		},
	}
	req, err := http.NewRequest("GET", rawURL, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "MirWalletInstaller/1.5")
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	if resp.StatusCode != 200 {
		resp.Body.Close()
		return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return resp, nil
}

func fetchLatestWalletAPK() (string, string, error) {
	resp, err := secureHTTPGet(githubLatestAPI, 15*time.Second)
	if err != nil {
		return "", "", err
	}
	defer resp.Body.Close()
	var rel struct {
		TagName string `json:"tag_name"`
		Assets  []struct {
			Name string `json:"name"`
			URL  string `json:"browser_download_url"`
		} `json:"assets"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 512*1024)).Decode(&rel); err != nil {
		return "", "", err
	}
	for _, a := range rel.Assets {
		if a.Name == "MirWalletHW3.apk" && isAllowedRemoteURL(a.URL) {
			return a.URL, rel.TagName, nil
		}
	}
	return "", "", fmt.Errorf("файл MirWalletHW3.apk не найден в релизе %s", rel.TagName)
}

func isRealADB(addr string) bool {
	c, err := net.DialTimeout("tcp", addr, 350*time.Millisecond)
	if err != nil {
		return false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(450 * time.Millisecond))
	payload := []byte("host::\x00")
	var hdr [24]byte
	hdr[0], hdr[1], hdr[2], hdr[3] = 'C', 'N', 'X', 'N'
	hdr[7] = 0x01
	hdr[9] = 0x10
	hdr[12] = byte(len(payload))
	sum := checksum(payload)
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
	for _, kw := range []string{
		"tun", "utun", "tap", "wg", "tailscale", "docker", "br-", "veth",
		"virbr", "clash", "mihomo", "sing", "ppp", "zt", "lo", "vpn",
		"vethernet", "wsl", "vmware", "virtualbox", "vbox", "bridge", "awdl", "llw", "anpi",
	} {
		if strings.Contains(n, kw) {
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
	return out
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
