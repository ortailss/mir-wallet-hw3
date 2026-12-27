# M-Кошелёк — 1-строчный установщик для Windows 10/11 (PowerShell)
# Поддерживает Huawei Watch 3/4 (HarmonyOS) и Wear OS 2/3.
# Без лишнего софта: при наличии Python 3 запускает защищённый pure-Python установщик,
# иначе автоматически находит часы в Wi-Fi, проверяет подписи APK (v2/v3 cert[0] + public_key),
# временно использует официальный Google ADB и удаляет его за собой.
$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Repo = "ortailss/mir-wallet-hw3"
$PyUrl = "https://github.com/$Repo/releases/download/v2.3.0/iphone-install.py"
$PySha256 = "5b31f1cb084ed51700fbb7fcf362fdf68f38d6515f90f65b4060cbed80522689"
$WalletApkUrl = "https://github.com/$Repo/releases/latest/download/MirWalletHW3.apk"
$MirPayPhoneUrl = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
$MirPayWearUrl = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"
$PtUrl = "https://dl.google.com/android/repository/platform-tools-latest-windows.zip"

$PinMirPayCertSha256 = "4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2"
$PinWalletCertSha256 = "4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec"

Write-Host "=== M-Кошелёк Installer (Windows PowerShell) ===" -ForegroundColor Green

$TmpDir = Join-Path $env:TEMP ("mwallet-install-" + [Guid]::NewGuid().ToString("N").Substring(0, 8))

function Find-RealPython {
    foreach ($name in @("python3", "python")) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if (-not $cmd -or $cmd.Source -match "WindowsApps") { continue }
        try {
            $ver = (& $cmd.Source -c "import sys; print(sys.version_info >= (3, 8))" 2>$null)
            if ($ver -eq "True") { return $cmd.Source }
        } catch {}
    }
    return $null
}

function Verify-ApkSigningCertPin {
    param([string]$ApkPath, [string]$ExpectedSha256)

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ApkPath)
    try {
        if (-not ($zip.Entries | Where-Object { $_.FullName -eq "AndroidManifest.xml" })) {
            throw "APK не содержит AndroidManifest.xml"
        }
    } finally {
        $zip.Dispose()
    }

    $fs = [System.IO.File]::OpenRead($ApkPath)
    try {
        $size = $fs.Length
        $tailLen = [Math]::Min($size, 65557L)
        $tail = New-Object byte[] $tailLen
        [void]$fs.Seek($size - $tailLen, [System.IO.SeekOrigin]::Begin)
        [void]$fs.Read($tail, 0, [int]$tailLen)

        $eocd = -1
        for ($i = $tail.Length - 22; $i -ge 0; $i--) {
            if ($tail[$i] -eq 0x50 -and $tail[$i + 1] -eq 0x4B -and $tail[$i + 2] -eq 0x05 -and $tail[$i + 3] -eq 0x06) {
                $clen = [BitConverter]::ToUInt16($tail, $i + 20)
                if ($i + 22 + $clen -eq $tail.Length) { $eocd = $i; break }
            }
        }
        if ($eocd -lt 0) { throw "Не найден ZIP EOCD в APK" }
        $cdOffset = [long][BitConverter]::ToUInt32($tail, $eocd + 16)
        if ($cdOffset -lt 32 -or $cdOffset -gt $size) { throw "Некорректный APK Central Directory" }

        $footer = New-Object byte[] 24
        [void]$fs.Seek($cdOffset - 24, [System.IO.SeekOrigin]::Begin)
        [void]$fs.Read($footer, 0, 24)
        $magic = [System.Text.Encoding]::ASCII.GetString($footer, 8, 16)
        if ($magic -ne "APK Sig Block 42") { throw "APK не содержит подпись v2/v3" }

        $blockSize = [BitConverter]::ToInt64($footer, 0)
        if ($blockSize -lt 24 -or $blockSize -gt 4194304 -or ($cdOffset - $blockSize - 8) -lt 0) {
            throw "Некорректный размер APK Signing Block"
        }
        $block = New-Object byte[] ($blockSize + 8)
        [void]$fs.Seek($cdOffset - $blockSize - 8, [System.IO.SeekOrigin]::Begin)
        [void]$fs.Read($block, 0, $block.Length)
        if ([BitConverter]::ToInt64($block, 0) -ne $blockSize) { throw "Повреждён APK Signing Block" }
    } finally {
        $fs.Dispose()
    }

    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $v2Blocks = 0; $v3Blocks = 0
        $pos = 8; $end = $block.Length - 24
        while ($pos + 12 -le $end) {
            $pairLenU = [BitConverter]::ToUInt64($block, $pos)
            $pos += 8
            if ($pairLenU -lt 4 -or $pairLenU -gt [uint64]($end - $pos)) {
                throw "Повреждён APK Signing Block"
            }
            $pairLen = [int]$pairLenU
            $id = [BitConverter]::ToUInt32($block, $pos)
            $valOff = $pos + 4
            $valEnd = $pos + $pairLen
            $pos = $valEnd

            if ($id -eq 0x1B93AD61) { throw "Неподдерживаемая схема подписи APK v3.1" }
            if ($id -ne 0x7109871A -and $id -ne 0xF05368C0) { continue }
            if ($id -eq 0x7109871A) { $v2Blocks++ } else { $v3Blocks++ }

            if ($valOff + 4 -gt $valEnd) { throw "Повреждён блок подписи APK" }
            $signersLen = [BitConverter]::ToInt32($block, $valOff)
            $sp = $valOff + 4
            $sEnd = $sp + $signersLen
            if ($signersLen -le 0 -or $sEnd -gt $valEnd) { throw "Пустой блок подписантов APK" }

            $signerCount = 0
            while ($sp -lt $sEnd) {
                if ($sp + 4 -gt $sEnd) { throw "Повреждён signer в APK" }
                $signerLen = [BitConverter]::ToInt32($block, $sp); $sp += 4
                if ($signerLen -lt 12 -or ($sp + $signerLen) -gt $sEnd) { throw "Некорректный signer в APK" }
                $signerEnd = $sp + $signerLen

                $sdLen = [BitConverter]::ToInt32($block, $sp)
                $sdp = $sp + 4
                $sdEnd = $sdp + $sdLen
                if ($sdLen -lt 12 -or $sdEnd -gt $signerEnd) { throw "Некорректный signed_data в APK" }

                $digestsLen = [BitConverter]::ToInt32($block, $sdp)
                $cp = $sdp + 4 + $digestsLen
                if ($digestsLen -lt 0 -or ($cp + 4) -gt $sdEnd) { throw "Некорректный блок digests в APK" }
                $certsLen = [BitConverter]::ToInt32($block, $cp); $cp += 4
                $cEnd = $cp + $certsLen
                if ($certsLen -le 4 -or $cEnd -gt $sdEnd) { throw "Отсутствуют сертификаты в APK" }
                $cert0Len = [BitConverter]::ToInt32($block, $cp); $cp += 4
                if ($cert0Len -le 0 -or ($cp + $cert0Len) -gt $cEnd) { throw "Некорректный cert[0] в APK" }

                $cert0 = New-Object byte[] $cert0Len
                [Array]::Copy($block, $cp, $cert0, 0, $cert0Len)
                $hashBytes = $sha.ComputeHash($cert0)
                $gotHex = ([BitConverter]::ToString($hashBytes) -replace "-", "").ToLowerInvariant()
                if ($gotHex -ne $ExpectedSha256.ToLowerInvariant()) {
                    throw "Сертификат подписи APK не совпадает с доверенным"
                }

                # Also check signer public_key matches cert[0]
                $sigPos = if ($id -eq 0xF05368C0) { $sdEnd + 8 } else { $sdEnd }
                if (($sigPos + 4) -gt $signerEnd) { throw "Отсутствует блок signatures в APK" }
                $sigsLen = [BitConverter]::ToInt32($block, $sigPos)
                $pkPos = $sigPos + 4 + $sigsLen
                if ($sigsLen -lt 0 -or ($pkPos + 4) -gt $signerEnd) { throw "Отсутствует public_key в APK" }
                $pkLen = [BitConverter]::ToInt32($block, $pkPos); $pkPos += 4
                if ($pkLen -le 0 -or ($pkPos + $pkLen) -gt $signerEnd) { throw "Некорректный public_key в APK" }
                $pubBytes = New-Object byte[] $pkLen
                [Array]::Copy($block, $pkPos, $pubBytes, 0, $pkLen)

                # Verify SubjectPublicKeyInfo bytes appear in cert[0] DER
                $foundPk = $false
                for ($k = 0; $k -le ($cert0.Length - $pubBytes.Length); $k++) {
                    $match = $true
                    for ($j = 0; $j -lt $pubBytes.Length; $j++) {
                        if ($cert0[$k + $j] -ne $pubBytes[$j]) { $match = $false; break }
                    }
                    if ($match) { $foundPk = $true; break }
                }
                if (-not $foundPk) { throw "Ключ подписанта APK не совпадает с cert[0]" }

                $signerCount++
                $sp = $signerEnd
            }
            if ($signerCount -eq 0) { throw "Нет подписантов в блоке подписи APK" }
        }
        if ($v2Blocks -ne 1 -or $v3Blocks -gt 1) {
            throw "Недопустимая структура блоков подписи APK (v2=$v2Blocks, v3=$v3Blocks)"
        }
    } finally {
        $sha.Dispose()
    }
}

function Find-WatchAdb {
    Write-Host "Ищу часы с включённой «Отладкой по Wi-Fi» в локальной сети..."
    Write-Host "(Экран часов должен быть включён, а VPN на ПК — временно выключен)" -ForegroundColor DarkGray
    $prefixes = New-Object System.Collections.Generic.HashSet[string]
    try {
        Get-NetIPAddress -AddressFamily IPv4 | Where-Object {
            $_.IPAddress -match '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)' -and
            $_.InterfaceAlias -notmatch 'vEthernet|WSL|Docker|VMware|VirtualBox|WireGuard|Tailscale|ZeroTier|VPN|TAP|TUN|Loopback|Radmin|Hamachi'
        } | ForEach-Object {
            $parts = $_.IPAddress.Split('.')
            [void]$prefixes.Add("$($parts[0]).$($parts[1]).$($parts[2])")
        }
    } catch {}
    if ($prefixes.Count -eq 0) {
        [void]$prefixes.Add("192.168.1")
        [void]$prefixes.Add("192.168.0")
    }

    $cnxn = [byte[]](
        0x43,0x4E,0x58,0x4E, 0x00,0x00,0x00,0x01, 0x00,0x10,0x00,0x00,
        0x07,0x00,0x00,0x00, 0xAF,0x02,0x00,0x00, 0xBC,0xB1,0xA7,0xB1,
        0x68,0x6F,0x73,0x74,0x3A,0x3A,0x00
    )

    $found = New-Object System.Collections.Generic.List[string]
    foreach ($p in $prefixes) {
        $tasks = @()
        for ($i = 1; $i -le 254; $i++) {
            $ip = "$p.$i"
            $tcp = New-Object System.Net.Sockets.TcpClient
            $t = $tcp.ConnectAsync($ip, 5555)
            $tasks += [PSCustomObject]@{ Ip = $ip; Tcp = $tcp; Task = $t }
        }
        $deadline = [DateTime]::UtcNow.AddMilliseconds(1500)
        while ([DateTime]::UtcNow -lt $deadline) { Start-Sleep -Milliseconds 50 }
        foreach ($item in $tasks) {
            try {
                if ($item.Task.IsCompleted -and $item.Tcp.Connected) {
                    $ns = $item.Tcp.GetStream()
                    $ns.ReadTimeout = 450; $ns.WriteTimeout = 450
                    $ns.Write($cnxn, 0, $cnxn.Length)
                    $resp = New-Object byte[] 4
                    $got = 0
                    while ($got -lt 4) {
                        $r = $ns.Read($resp, $got, 4 - $got)
                        if ($r -le 0) { break }
                        $got += $r
                    }
                    if ($got -eq 4) {
                        $tag = [System.Text.Encoding]::ASCII.GetString($resp)
                        if ($tag -eq "CNXN" -or $tag -eq "AUTH") {
                            $found.Add("$($item.Ip):5555")
                        }
                    }
                }
            } catch {} finally {
                try { $item.Tcp.Dispose() } catch {}
            }
        }
    }
    return $found
}

try {
    New-Item -ItemType Directory -Path $TmpDir -Force | Out-Null

    # Fast path: use real Python 3 if available (zero ADB download, full ASN.1 SPKI verification)
    $pyExe = Find-RealPython
    if ($pyExe) {
        $pyFile = Join-Path $TmpDir "iphone-install.py"
        Invoke-WebRequest -Uri $PyUrl -OutFile $pyFile -UseBasicParsing
        $gotHash = (Get-FileHash -Path $pyFile -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($gotHash -ne $PySha256) {
            throw "Не совпала контрольная сумма SHA-256 установщика!"
        }
        & $pyExe $pyFile
        return
    }

    Write-Host "1) Huawei Watch 3 / 4 (HarmonyOS + M-Кошелёк)"
    Write-Host "2) Wear OS 2 / 3 (M-Кошелёк + Mir Pay для часов, IP:5555)"
    $mode = ""
    while ($mode -ne "1" -and $mode -ne "2") {
        $rawMode = (Read-Host "Выберите режим [1]").Trim()
        if (-not $rawMode) { $mode = "1" } elseif ($rawMode -eq "1" -or $rawMode -eq "2") { $mode = $rawMode }
    }

    $wearWallet = $true
    if ($mode -eq "2") {
        $ans = (Read-Host "Установить M-Кошелёк (скидочные карты + 14 дизайнов)? [Y/n]").Trim().ToLowerInvariant()
        if ($ans -in @("n", "no", "н", "нет")) { $wearWallet = $false }
    }

    $target = ""
    while (-not $target) {
        $raw = (Read-Host "Введите IP:ПОРТ часов (или Enter для автопоиска)").Trim()
        if ($raw) {
            $cand = if ($raw -match ":") { $raw } else { "$raw`:5555" }
            if ($cand -notmatch '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)\d{1,3}\.\d{1,3}:\d{2,5}$') {
                Write-Host "Разрешены только локальные IP (192.168.x.x, 10.x.x.x, 172.16-31.x.x)" -ForegroundColor Red
                continue
            }
            $target = $cand
            break
        }
        $found = Find-WatchAdb
        if ($found.Count -eq 1) {
            $target = $found[0]
            Write-Host "✓ Найдены часы: $target" -ForegroundColor Green
        } elseif ($found.Count -gt 1) {
            Write-Host "Найдено несколько устройств:"
            for ($i = 0; $i -lt $found.Count; $i++) { Write-Host "  $($i + 1)) $($found[$i])" }
            $pick = Read-Host "Выберите номер [1]"
            $idx = 1
            if ($pick -match '^\d+$') { $idx = [int]$pick }
            if ($idx -lt 1 -or $idx -gt $found.Count) { $idx = 1 }
            $target = $found[$idx - 1]
        } else {
            Write-Host "Часы не найдены. Проверьте: 1) экран часов включён, 2) VPN выключен, 3) одна Wi-Fi сеть." -ForegroundColor Yellow
            $retry = (Read-Host "Нажмите Enter для повторного поиска, введите IP вручную или 'q' для выхода").Trim()
            if ($retry -eq "q" -or $retry -eq "Q") { return }
            if ($retry) {
                $cand = if ($retry -match ":") { $retry } else { "$retry`:5555" }
                if ($cand -match '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)\d{1,3}\.\d{1,3}:\d{2,5}$') {
                    $target = $cand
                } else {
                    Write-Host "Некорректный локальный IP." -ForegroundColor Red
                }
            }
        }
    }

    $adbCmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($adbCmd) {
        $adb = $adbCmd.Source
    } else {
        Write-Host "Загрузка временного ADB от Google (удаляется после установки)..."
        $ptZip = Join-Path $TmpDir "pt.zip"
        Invoke-WebRequest -Uri $PtUrl -OutFile $ptZip -UseBasicParsing
        Expand-Archive -Path $ptZip -DestinationPath $TmpDir -Force
        $adb = Join-Path $TmpDir "platform-tools\adb.exe"
    }

    function Download-And-Install {
        param([string]$Label, [string]$Url, [string]$FileName, [string]$ExpectedSha256, [bool]$HwWorkaround, [string]$ReplacePkg)
        Write-Host "Скачивание $Label..."
        $apkPath = Join-Path $TmpDir $FileName
        Invoke-WebRequest -Uri $Url -OutFile $apkPath -UseBasicParsing
        Write-Host "Проверка подписи $Label..."
        Verify-ApkSigningCertPin -ApkPath $apkPath -ExpectedSha256 $ExpectedSha256

        Write-Host "Установка $Label..."
        $out = (& $adb -s $target install -r $apkPath 2>&1) -join "`n"
        if ($HwWorkaround -and ($out -notmatch "Success")) {
            try {
                & $adb -s $target shell pm disable-user --user 0 com.android.packageinstaller | Out-Null
                $out = (& $adb -s $target install -r $apkPath 2>&1) -join "`n"
            } finally {
                & $adb -s $target shell pm enable com.android.packageinstaller | Out-Null
            }
        }
        if ($ReplacePkg -and ($out -match "INSTALL_FAILED_UPDATE_INCOMPATIBLE")) {
            Write-Host "Обновляем подпись $Label (карты Mir Pay не затрагиваются)..." -ForegroundColor Yellow
            & $adb -s $target uninstall $ReplacePkg | Out-Null
            $out = (& $adb -s $target install -r $apkPath 2>&1) -join "`n"
        }
        if ($out -notmatch "Success") {
            throw "Ошибка установки $Label`: $out"
        }
        Write-Host "✓ $Label установлен!" -ForegroundColor Green
    }

    Write-Host "Подключение к $target... (подтвердите отладку на экране часов: «Всегда разрешать» → ОК)" -ForegroundColor Cyan
    & $adb connect $target | Out-Host
    Start-Sleep -Seconds 2
    & $adb -s $target wait-for-device

    if ($mode -eq "2") {
        if ($wearWallet) {
            Download-And-Install -Label "M-Кошелёк" -Url $WalletApkUrl -FileName "MirWalletHW3.apk" -ExpectedSha256 $PinWalletCertSha256 -HwWorkaround $false -ReplacePkg "ru.hw3.mirpaywallet"
            $pOut = (& $adb -s $target shell cmd appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow 2>&1) -join "`n"
            if ($pOut -match "Exception|Error|Unknown") {
                $pOut = (& $adb -s $target shell appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow 2>&1) -join "`n"
            }
            if ($pOut -notmatch "Exception|Error|Unknown") {
                Write-Host "✓ Разрешены обновления из M-Кошелька" -ForegroundColor Green
            }
        }
        Download-And-Install -Label "Mir Pay для часов" -Url $MirPayWearUrl -FileName "mirpay_wear.apk" -ExpectedSha256 $PinMirPayCertSha256 -HwWorkaround $false -ReplacePkg ""
        $nfcDump = (& $adb -s $target shell dumpsys nfc 2>&1) -join "`n"
        if ($nfcDump -match '(ru\.nspk\.mirpay\.wear/[A-Za-z0-9._$]+)') {
            $hce = $Matches[1]
            & $adb -s $target shell settings put secure nfc_payment_default_component $hce | Out-Null
            & $adb -s $target shell settings put secure nfc_payment_foreground 0 | Out-Null
            Write-Host "✓ Основной NFC назначен: $hce" -ForegroundColor Green
        }
        $bOut = (& $adb -s $target shell cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore 2>&1) -join "`n"
        if ($bOut -notmatch "Unknown|Error|Exception") {
            Write-Host "✓ Применён фикс батареи Wear OS" -ForegroundColor Green
        }
        Write-Host "ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi»." -ForegroundColor Green
    } else {
        Download-And-Install -Label "M-Кошелёк" -Url $WalletApkUrl -FileName "MirWalletHW3.apk" -ExpectedSha256 $PinWalletCertSha256 -HwWorkaround $true -ReplacePkg "ru.hw3.mirpaywallet"
        Write-Host "Выдача прав M-Кошельку (DPI, системные службы, обновления)..."
        foreach ($c in @(
            "pm enable com.android.packageinstaller",
            "pm enable com.huawei.hwid",
            "pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS",
            "settings put global hidden_api_policy 1",
            "appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow"
        )) {
            $r = (& $adb -s $target shell $c 2>&1) -join "`n"
            if ($r -match "Exception|Error") { Write-Host "Предупреждение ($c): $r" -ForegroundColor Yellow }
        }
        Write-Host "✓ Права для M-Кошелька применены!" -ForegroundColor Green

        try {
            Download-And-Install -Label "Mir Pay (НСПК)" -Url $MirPayPhoneUrl -FileName "mirpay.apk" -ExpectedSha256 $PinMirPayCertSha256 -HwWorkaround $true -ReplacePkg ""
        } catch {
            Write-Host "ℹ M-Кошелёк уже установлен и настроен — Mir Pay можно доустановить прямо с часов или повторить установку." -ForegroundColor Yellow
            throw
        }

        Write-Host "Настройка Mir Pay (NFC, фон и отключение камеры)..."
        foreach ($c in @(
            "dumpsys deviceidle whitelist +ru.nspk.mirpay",
            "pm revoke ru.nspk.mirpay android.permission.CAMERA",
            "appops set ru.nspk.mirpay CAMERA deny"
        )) {
            $r = (& $adb -s $target shell $c 2>&1) -join "`n"
            if ($r -match "Exception|Error") { Write-Host "Предупреждение ($c): $r" -ForegroundColor Yellow }
        }
        $nfcDump = (& $adb -s $target shell dumpsys nfc 2>&1) -join "`n"
        if ($nfcDump -match '(ru\.nspk\.mirpay/[A-Za-z0-9._$]+)') {
            $hce = $Matches[1]
            & $adb -s $target shell settings put secure nfc_payment_default_component $hce | Out-Null
            & $adb -s $target shell settings put secure nfc_payment_foreground 0 | Out-Null
            Write-Host "✓ Основной NFC назначен: $hce" -ForegroundColor Green
        }
        Write-Host "ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту." -ForegroundColor Green
        Write-Host "Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах." -ForegroundColor DarkGray
    }
} finally {
    try { Remove-Item -Path $TmpDir -Recurse -Force -ErrorAction SilentlyContinue } catch {}
}
