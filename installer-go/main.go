package main

import (
	"archive/zip"
	"bufio"
	"bytes"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	_ "embed"
	"encoding/binary"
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
	"sync/atomic"
	"time"
)

const (
	githubRepo          = "ortailss/mir-wallet-hw3"
	githubLatestPage    = "https://github.com/" + githubRepo + "/releases/latest"
	githubLatestAPI     = "https://api.github.com/repos/" + githubRepo + "/releases/latest"
	mirPayPhoneURL      = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
	mirPayWearURL       = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"
	pinMirPayCertSHA256 = "4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2"
	pinWalletCertSHA256 = "4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec"
	maxAPKBytes         = 200 * 1024 * 1024
)

var (
	hcePattern  = regexp.MustCompile(`ru\.nspk\.mirpay/[A-Za-z0-9._$]+`)
	tagPattern  = regexp.MustCompile(`^[A-Za-z0-9._-]+$`)
	scanRunning atomic.Bool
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
	if _, err := rand.Read(b); err != nil {
		panic("CSPRNG failure: " + err.Error())
	}
	return hex.EncodeToString(b)
}

func isAllowedHost(host string, boundPort string, lan bool) bool {
	h, p, err := net.SplitHostPort(strings.ToLower(strings.TrimSpace(host)))
	if err != nil || p != boundPort {
		return false
	}
	if h == "127.0.0.1" || h == "localhost" {
		return true
	}
	if lan {
		if ip := net.ParseIP(h); ip != nil && ip.To4() != nil && isPrivateLAN(ip.To4()) {
			return true
		}
	}
	return false
}

func isAllowedOrigin(origin string, boundPort string, lan bool) bool {
	if origin == "" {
		return true
	}
	u, err := url.Parse(origin)
	if err != nil || u.Scheme != "http" || u.Path != "" || u.RawQuery != "" || u.Fragment != "" {
		return false
	}
	return isAllowedHost(u.Host, boundPort, lan)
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
		if !isAllowedOrigin(r.Header.Get("Origin"), port, *lanMode) {
			http.Error(w, "Cross-origin request blocked", http.StatusForbidden)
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
		w.Header().Set("Referrer-Policy", "no-referrer")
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
		setSecurityHeaders(w)
		if !checkAPI(w, r) {
			return
		}
		state.mu.Lock()
		busy := state.running
		state.mu.Unlock()
		if busy || !scanRunning.CompareAndSwap(false, true) {
			http.Error(w, "Поиск или установка уже выполняются", http.StatusConflict)
			return
		}
		defer scanRunning.Store(false)
		found := scanLocalADB()
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"found": found})
	})
	mux.HandleFunc("/api/status", func(w http.ResponseWriter, r *http.Request) {
		setSecurityHeaders(w)
		if !checkAPI(w, r) {
			return
		}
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
		setSecurityHeaders(w)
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
		if scanRunning.Load() {
			http.Error(w, "Дождитесь завершения поиска часов", http.StatusConflict)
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
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      30 * time.Second,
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

// verifyAPKSigningCertPin parses the APK Signing Block (v2/v3) and verifies that
// AndroidManifest.xml is present and the signer certificate matches expectedSHA256.
// Android pm install then cryptographically verifies every byte of the APK against this certificate.
func verifyAPKSigningCertPin(apkPath, expectedSHA256 string) error {
	zr, err := zip.OpenReader(apkPath)
	if err != nil {
		return fmt.Errorf("APK не является валидным ZIP: %w", err)
	}
	hasManifest := false
	for _, f := range zr.File {
		if f.Name == "AndroidManifest.xml" {
			hasManifest = true
			break
		}
	}
	_ = zr.Close()
	if !hasManifest {
		return errors.New("APK не содержит AndroidManifest.xml")
	}

	f, err := os.Open(apkPath)
	if err != nil {
		return err
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		return err
	}
	size := st.Size()
	tailLen := int64(65557)
	if size < tailLen {
		tailLen = size
	}
	tail := make([]byte, tailLen)
	if _, err := f.ReadAt(tail, size-tailLen); err != nil {
		return err
	}
	eocdPos := -1
	for i := len(tail) - 22; i >= 0; i-- {
		if binary.LittleEndian.Uint32(tail[i:i+4]) == 0x06054b50 {
			commentLen := int(binary.LittleEndian.Uint16(tail[i+20 : i+22]))
			if i+22+commentLen == len(tail) {
				eocdPos = i
				break
			}
		}
	}
	if eocdPos < 0 {
		return errors.New("не найден ZIP EOCD в APK")
	}
	cdOffset := int64(binary.LittleEndian.Uint32(tail[eocdPos+16 : eocdPos+20]))
	if cdOffset < 32 || cdOffset > size {
		return errors.New("некорректное смещение Central Directory в APK")
	}
	var footer [24]byte
	if _, err := f.ReadAt(footer[:], cdOffset-24); err != nil {
		return err
	}
	if !bytes.Equal(footer[8:24], []byte("APK Sig Block 42")) {
		return errors.New("APK не содержит APK Signing Block v2/v3")
	}
	blockSize := int64(binary.LittleEndian.Uint64(footer[0:8]))
	if blockSize < 24 || blockSize > 4*1024*1024 || cdOffset-blockSize-8 < 0 {
		return errors.New("некорректный размер APK Signing Block")
	}
	block := make([]byte, blockSize+8)
	if _, err := f.ReadAt(block, cdOffset-blockSize-8); err != nil {
		return err
	}
	if int64(binary.LittleEndian.Uint64(block[0:8])) != blockSize {
		return errors.New("повреждён APK Signing Block")
	}

	readLP := func(buf []byte) ([]byte, []byte, bool) {
		if len(buf) < 4 {
			return nil, nil, false
		}
		l := int(binary.LittleEndian.Uint32(buf[0:4]))
		if l < 0 || 4+l > len(buf) {
			return nil, nil, false
		}
		return buf[4 : 4+l], buf[4+l:], true
	}

	pos := 8
	end := len(block) - 24
	for pos+12 <= end {
		pairLen := int(binary.LittleEndian.Uint64(block[pos : pos+8]))
		pos += 8
		if pairLen < 4 || pos+pairLen > end {
			break
		}
		id := binary.LittleEndian.Uint32(block[pos : pos+4])
		val := block[pos+4 : pos+pairLen]
		pos += pairLen
		if id != 0x7109871a && id != 0xf05368c0 {
			continue
		}
		signers, _, ok := readLP(val)
		if !ok {
			continue
		}
		for len(signers) > 0 {
			var signer []byte
			signer, signers, ok = readLP(signers)
			if !ok {
				break
			}
			signedData, _, ok := readLP(signer)
			if !ok {
				continue
			}
			_, rest, ok := readLP(signedData) // skip digests
			if !ok {
				continue
			}
			certs, _, ok := readLP(rest)
			if !ok {
				continue
			}
			for len(certs) > 0 {
				var certDER []byte
				certDER, certs, ok = readLP(certs)
				if !ok {
					break
				}
				sum := sha256.Sum256(certDER)
				if strings.EqualFold(hex.EncodeToString(sum[:]), expectedSHA256) {
					return nil
				}
			}
		}
	}
	return errors.New("сертификат подписи APK не совпадает с доверенным")
}

func streamInstallAPK(adb *ADBClient, label, apkURL, remotePath, expectedCertSHA256, replacePkgOnMismatch string, huaweiWorkaround bool) error {
	state.logf("Скачивание %s...", label)
	resp, err := secureHTTPGet(apkURL, 5*time.Minute)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	tmpFile, err := os.CreateTemp("", "mwallet-*.apk")
	if err != nil {
		return err
	}
	tmpPath := tmpFile.Name()
	defer os.Remove(tmpPath)

	written, err := io.Copy(tmpFile, io.LimitReader(resp.Body, maxAPKBytes+1))
	_ = tmpFile.Close()
	if err != nil {
		return err
	}
	if written > maxAPKBytes {
		return errors.New("превышен максимальный размер APK")
	}
	if resp.ContentLength > 0 && written != resp.ContentLength {
		return fmt.Errorf("загрузка прервана (%d из %d байт)", written, resp.ContentLength)
	}

	state.logf("Проверка подписи %s...", label)
	if err := verifyAPKSigningCertPin(tmpPath, expectedCertSHA256); err != nil {
		return err
	}

	f, err := os.Open(tmpPath)
	if err != nil {
		return err
	}
	defer f.Close()

	state.logf("Передача %s на часы...", label)
	pushed := false
	defer func() {
		if !pushed {
			_, _ = adb.Shell("rm -f '" + remotePath + "'")
		}
	}()
	if err := adb.PushStream(remotePath, f, written, maxAPKBytes, func(loaded, total int64) {
		if total > 0 {
			state.logf("Передача %s: %d%%", label, loaded*100/total)
		} else {
			state.logf("Передача %s: %.1f МБ", label, float64(loaded)/(1024*1024))
		}
	}); err != nil {
		return err
	}
	pushed = true

	state.logf("Установка %s...", label)
	var cmd string
	if huaweiWorkaround {
		cmd = "trap 'pm enable com.android.packageinstaller >/dev/null 2>&1; rm -f " + remotePath + " >/dev/null 2>&1' EXIT HUP PIPE TERM; " +
			"OUT=$(pm install -r '" + remotePath + "' 2>&1); " +
			"case \"$OUT\" in *Success*) ;; *) " +
			"pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1; " +
			"OUT=$(pm install -r '" + remotePath + "' 2>&1); " +
			"pm enable com.android.packageinstaller >/dev/null 2>&1;; esac; " +
			"echo \"$OUT\""
	} else {
		cmd = "trap 'rm -f " + remotePath + " >/dev/null 2>&1' EXIT HUP PIPE TERM; pm install -r '" + remotePath + "' 2>&1"
	}

	out, err := adb.Shell(cmd)
	if replacePkgOnMismatch != "" && strings.Contains(out, "INSTALL_FAILED_UPDATE_INCOMPATIBLE") {
		state.logf("Обновляем подпись %s (переустановка приложения, карты Mir Pay не затрагиваются)...", label)
		_, _ = adb.Shell("pm uninstall '" + replacePkgOnMismatch + "'")
		// Re-push since trap cleaned up remotePath
		_, _ = f.Seek(0, io.SeekStart)
		if perr := adb.PushStream(remotePath, f, written, maxAPKBytes, nil); perr != nil {
			return perr
		}
		out, err = adb.Shell(cmd)
	}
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
		if err := streamInstallAPK(adb, "M-Кошелёк "+ver, walletURL, "/data/local/tmp/mirwallet.apk", pinWalletCertSHA256, "ru.hw3.mirpaywallet", true); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.InstallMirPay {
		if err := streamInstallAPK(adb, "Mir Pay (НСПК)", mirPayPhoneURL, "/data/local/tmp/mirpay.apk", pinMirPayCertSHA256, "", true); err != nil {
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
	if req.InstallWallet {
		walletURL, ver, err := fetchLatestWalletAPK()
		if err != nil {
			state.logf("ОШИБКА поиска M-Кошелёк на GitHub: %v", err)
			return
		}
		if err := streamInstallAPK(adb, "M-Кошелёк "+ver, walletURL, "/data/local/tmp/mirwallet.apk", pinWalletCertSHA256, "ru.hw3.mirpaywallet", false); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
		out, err := adb.Shell("appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow")
		if err != nil || strings.Contains(out, "Exception") || strings.Contains(out, "Error") {
			state.logf("ℹ Право на обновления запросится при первом обновлении на часах")
		} else {
			state.logf("✓ Разрешены обновления из M-Кошелька (REQUEST_INSTALL_PACKAGES)")
		}
	}

	if req.InstallMirPay {
		if err := streamInstallAPK(adb, "Mir Pay для часов (Wear OS)", mirPayWearURL, "/data/local/tmp/mirpay_wear.apk", pinMirPayCertSHA256, "", false); err != nil {
			state.logf("ОШИБКА: %v", err)
			return
		}
	}

	if req.WearBatteryFix {
		out, err := adb.Shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore")
		if err != nil || strings.Contains(out, "Unknown") || strings.Contains(out, "Error") || strings.Contains(out, "Exception") {
			state.logf("ℹ Фикс RUN_ANY_IN_BACKGROUND не поддерживается на этой версии Wear OS (не критично)")
		} else {
			state.logf("✓ Применён фикс экономии батареи (RUN_ANY_IN_BACKGROUND ignore)")
		}
	}

	state.logf("ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi».")
}

func isAllowedRemoteURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil || !strings.EqualFold(u.Scheme, "https") || u.User != nil {
		return false
	}
	if p := u.Port(); p != "" && p != "443" {
		return false
	}
	host := strings.ToLower(u.Hostname())
	switch host {
	case "github.com":
		return strings.HasPrefix(u.Path, "/"+githubRepo+"/releases/")
	case "api.github.com":
		return strings.HasPrefix(u.Path, "/repos/"+githubRepo+"/")
	case "objects.githubusercontent.com", "release-assets.githubusercontent.com", "usi3nwfnm7.a.trbcdn.net":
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
	req.Header.Set("User-Agent", "MirWalletInstaller/2.1.0")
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
	// Primary: follow github.com/releases/latest Location header (avoids 60 req/hr API rate limit)
	noRedir := &http.Client{
		Timeout: 12 * time.Second,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	if req, err := http.NewRequest("GET", githubLatestPage, nil); err == nil {
		req.Header.Set("User-Agent", "MirWalletInstaller/2.1.0")
		if resp, err := noRedir.Do(req); err == nil {
			loc := resp.Header.Get("Location")
			resp.Body.Close()
			if idx := strings.LastIndex(loc, "/releases/tag/"); idx >= 0 {
				tag := strings.Split(loc[idx+len("/releases/tag/"):], "?")[0]
				if tagPattern.MatchString(tag) {
					dl := fmt.Sprintf("https://github.com/%s/releases/download/%s/MirWalletHW3.apk", githubRepo, tag)
					return dl, tag, nil
				}
			}
		}
	}

	// Fallback: GitHub REST API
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
		"amnezia", "xray", "v2ray", "nekoray", "nord", "proton", "mullvad", "radmin", "hyper-v", "zerotier",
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
