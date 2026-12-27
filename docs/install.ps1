# M-Кошелёк + Mir Pay — единый установщик для Windows (PowerShell 5.1 / 7)
# Huawei Watch 3 / 4 (HarmonyOS) и Wear OS 2 / 3.
# С открытым исходным кодом: https://github.com/ortailss/mir-wallet-hw3

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
try {
    [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    [Console]::InputEncoding  = [System.Text.Encoding]::UTF8
} catch {}

$REPO        = "ortailss/mir-wallet-hw3"
$RELEASE_TAG = "v2.3.1"
$PY_URL      = "https://github.com/$REPO/releases/download/$RELEASE_TAG/iphone-install.py"
$PY_SHA256   = "31a88019e541509f2ea848ea6548a8c92da6104371094dde9b82d586e5a8bf3f"
$MIRPAY_PH   = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
$MIRPAY_WR   = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"
$PT_URL      = "https://dl.google.com/android/repository/platform-tools_r37.0.4-win.zip"
$PT_SHA256   = "03970b47fa3fa4115287c1ed1a47226bbee4d7af467abf42b31ddcdbac02722a"
$PIN_WALLET  = "4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec"
$PIN_MIRPAY  = "4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2"
$ALLOWED_HOSTS = @(
    "github.com",
    "api.github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "usi3nwfnm7.a.trbcdn.net",
    "dl.google.com"
)

$V2_ID  = [uint32]'0x7109871A'
$V3_ID  = [uint32]'0xF05368C0'
$V31_ID = [uint32]'0x1B93AD61'
$AXML_NO_NS = [uint32]'0xFFFFFFFF'

function Test-AllowedUrl([string]$Url) {
    $u = $null
    if (-not [Uri]::TryCreate($Url, [UriKind]::Absolute, [ref]$u)) { return $false }
    if ($u.Scheme -ne "https") { return $false }
    if (-not [string]::IsNullOrEmpty($u.UserInfo)) { return $false }
    if (-not $u.IsDefaultPort -and $u.Port -ne 443) { return $false }
    $lowPath = $u.AbsolutePath.ToLowerInvariant()
    foreach ($bad in @("..", "\", "%2e", "%2f", "%5c")) {
        if ($lowPath.Contains($bad)) { return $false }
    }
    $h = $u.Host.ToLowerInvariant()
    if ($ALLOWED_HOSTS -notcontains $h) { return $false }
    if ($h -eq "github.com" -and -not $u.AbsolutePath.StartsWith("/$REPO/releases/")) { return $false }
    if ($h -eq "api.github.com" -and -not $u.AbsolutePath.StartsWith("/repos/$REPO/")) { return $false }
    return $true
}

function Invoke-SafeDownload([string]$Url, [string]$OutFile, [long]$MaxBytes = 209715200, [int]$TimeoutMs = 30000) {
    $cur = $Url
    for ($hop = 0; $hop -lt 6; $hop++) {
        if (-not (Test-AllowedUrl $cur)) {
            throw "Запрещённый URL загрузки: $cur"
        }
        $req = [System.Net.HttpWebRequest]::Create($cur)
        $req.AllowAutoRedirect = $false
        $req.Timeout = $TimeoutMs
        $req.ReadWriteTimeout = 90000
        $req.UserAgent = "MirPayInstaller-Win/2.3.1"
        $resp = $null
        try {
            $resp = $req.GetResponse()
        } catch [System.Net.WebException] {
            if ($_.Exception.Response) {
                $resp = $_.Exception.Response
            } else {
                throw
            }
        }
        try {
            $code = [int]$resp.StatusCode
            if ($code -in @(301, 302, 303, 307, 308)) {
                $loc = $resp.Headers["Location"]
                if (-not $loc) { throw "Пустой редирект при загрузке $cur" }
                $cur = ([Uri]::new([Uri]$cur, $loc)).AbsoluteUri
                continue
            }
            if ($code -lt 200 -or $code -ge 300) {
                throw "HTTP $code при загрузке $cur"
            }
            $rs = $resp.GetResponseStream()
            $fs = [System.IO.File]::Create($OutFile)
            try {
                $buf = New-Object byte[] 65536
                [long]$total = 0
                while (($n = $rs.Read($buf, 0, $buf.Length)) -gt 0) {
                    $total += $n
                    if ($total -gt $MaxBytes) {
                        throw "Превышен максимальный размер файла ($MaxBytes байт)"
                    }
                    $fs.Write($buf, 0, $n)
                }
            } finally {
                $fs.Dispose()
                $rs.Dispose()
            }
            return
        } finally {
            if ($resp) { $resp.Dispose() }
        }
    }
    throw "Слишком много редиректов при загрузке $Url"
}

function Get-LatestWalletRelease() {
    $cur = "https://github.com/$REPO/releases/latest"
    if (-not (Test-AllowedUrl $cur)) { throw "Запрещённый URL" }
    $req = [System.Net.HttpWebRequest]::Create($cur)
    $req.AllowAutoRedirect = $false
    $req.Timeout = 20000
    $req.UserAgent = "MirPayInstaller-Win/2.3.1"
    $resp = $null
    try {
        $resp = $req.GetResponse()
    } catch [System.Net.WebException] {
        if ($_.Exception.Response) { $resp = $_.Exception.Response } else { throw }
    }
    try {
        $loc = $resp.Headers["Location"]
        if ($loc -and $loc -match "/releases/tag/([A-Za-z0-9._-]+)$") {
            $tag = $Matches[1]
            return @{
                Tag = $tag
                Url = "https://github.com/$REPO/releases/download/$tag/MirWalletHW3.apk"
            }
        }
    } finally {
        if ($resp) { $resp.Dispose() }
    }
    return @{
        Tag = $RELEASE_TAG
        Url = "https://github.com/$REPO/releases/download/$RELEASE_TAG/MirWalletHW3.apk"
    }
}

function Find-RealPython {
    $candidates = @(
        @{ Name = "python3"; Args = @() },
        @{ Name = "python";  Args = @() },
        @{ Name = "py";      Args = @("-3") }
    )
    foreach ($c in $candidates) {
        $cmds = @(Get-Command $c.Name -All -ErrorAction SilentlyContinue)
        foreach ($cmd in $cmds) {
            $src = $cmd.Source
            if (-not $src -or $src -like "*\Microsoft\WindowsApps\*") { continue }
            try {
                $prevEap = $ErrorActionPreference
                $ErrorActionPreference = "Continue"
                try {
                    & $src @($c.Args) -c "import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)" 2>$null | Out-Null
                    $ok = ($LASTEXITCODE -eq 0)
                } finally {
                    $ErrorActionPreference = $prevEap
                }
                if ($ok) {
                    return @{ Exe = $src; Args = $c.Args }
                }
            } catch {}
        }
    }
    return $null
}

function Read-Exact([System.IO.Stream]$Stream, [byte[]]$Buf, [int]$Count) {
    $off = 0
    while ($off -lt $Count) {
        $n = $Stream.Read($Buf, $off, $Count - $off)
        if ($n -le 0) { throw "Неожиданный конец файла APK" }
        $off += $n
    }
}

function Read-U32([byte[]]$Buf, [int]$Pos) {
    return [long][BitConverter]::ToUInt32($Buf, $Pos)
}

function Read-DerTlv([byte[]]$Buf, [int]$Pos) {
    if ($Pos -ge $Buf.Length) { throw "Повреждён DER сертификата" }
    $tag = $Buf[$Pos]; $Pos++
    if ($Pos -ge $Buf.Length) { throw "Повреждён DER сертификата" }
    $first = $Buf[$Pos]; $Pos++
    [int]$len = 0
    if ($first -lt 0x80) {
        $len = [int]$first
    } else {
        $nbytes = [int]($first -band 0x7F)
        if ($nbytes -eq 0 -or $nbytes -gt 4 -or ($Pos + $nbytes) -gt $Buf.Length) {
            throw "Повреждённая длина DER сертификата"
        }
        for ($k = 0; $k -lt $nbytes; $k++) {
            $len = ($len -shl 8) -bor [int]$Buf[$Pos + $k]
        }
        $Pos += $nbytes
    }
    $valEnd = $Pos + $len
    if ($len -lt 0 -or $valEnd -gt $Buf.Length) { throw "Усечённый DER сертификата" }
    return @{ Tag = $tag; ValStart = $Pos; ValEnd = $valEnd }
}

function Get-CertSpki([byte[]]$CertDer) {
    $outer = Read-DerTlv $CertDer 0
    if ($outer.Tag -ne 0x30) { throw "Некорректный X.509 Certificate" }
    $tbs = Read-DerTlv $CertDer $outer.ValStart
    if ($tbs.Tag -ne 0x30 -or $tbs.ValEnd -gt $outer.ValEnd) { throw "Некорректный TBSCertificate" }
    $pos = $tbs.ValStart
    $firstField = Read-DerTlv $CertDer $pos
    if ($firstField.Tag -eq 0xA0) { $pos = $firstField.ValEnd }
    for ($i = 0; $i -lt 5; $i++) {
        $f = Read-DerTlv $CertDer $pos
        $pos = $f.ValEnd
    }
    $spkiStart = $pos
    $spki = Read-DerTlv $CertDer $spkiStart
    if ($spki.Tag -ne 0x30 -or $spki.ValEnd -gt $tbs.ValEnd) {
        throw "Не найден SubjectPublicKeyInfo в сертификате"
    }
    $spkiLen = $spki.ValEnd - $spkiStart
    $out = New-Object byte[] $spkiLen
    [Array]::Copy($CertDer, $spkiStart, $out, 0, $spkiLen)
    return ,$out
}

function Parse-AxmlPackage([byte[]]$Buf) {
    if ($Buf.Length -lt 8) { return "" }
    [int]$pos = [int][BitConverter]::ToUInt16($Buf, 2)
    $strings = $null
    while ($pos -ge 0 -and ($pos + 8) -le $Buf.Length) {
        $ctype = [int][BitConverter]::ToUInt16($Buf, $pos)
        $chdr  = [int][BitConverter]::ToUInt16($Buf, $pos + 2)
        $csize = Read-U32 $Buf ($pos + 4)
        if ($csize -le 8 -or $chdr -lt 8 -or ($pos + $csize) -gt $Buf.Length) { break }
        if ($ctype -eq 0x0001 -and ($pos + 24) -le $Buf.Length) {
            $scount = Read-U32 $Buf ($pos + 8)
            $flags  = Read-U32 $Buf ($pos + 16)
            $soff   = Read-U32 $Buf ($pos + 20)
            if ($scount -gt 20000 -or ($pos + $chdr + $scount * 4) -gt $Buf.Length) { break }
            $isUtf8 = (($flags -band 0x100) -ne 0)
            $strings = New-Object string[] ([int]$scount)
            [long]$sbase = $pos + $soff
            for ($i = 0; $i -lt $scount; $i++) {
                $off = Read-U32 $Buf ($pos + $chdr + $i * 4)
                [long]$p = $sbase + $off
                if ($p -lt 0 -or ($p + 2) -ge $Buf.Length) { $strings[$i] = ""; continue }
                if ($isUtf8) {
                    $clen = [int]$Buf[$p]; $p++
                    if (($clen -band 0x80) -ne 0 -and $p -lt $Buf.Length) { $p++ }
                    if ($p -ge $Buf.Length) { $strings[$i] = ""; continue }
                    $blen = [int]$Buf[$p]; $p++
                    if (($blen -band 0x80) -ne 0 -and $p -lt $Buf.Length) {
                        $blen = (($blen -band 0x7F) -shl 8) -bor [int]$Buf[$p]; $p++
                    }
                    if (($p + $blen) -le $Buf.Length) {
                        $strings[$i] = [System.Text.Encoding]::UTF8.GetString($Buf, [int]$p, $blen)
                    } else { $strings[$i] = "" }
                } else {
                    $clen = [int][BitConverter]::ToUInt16($Buf, [int]$p); $p += 2
                    if (($clen -band 0x8000) -ne 0 -and ($p + 2) -le $Buf.Length) {
                        $clen = (($clen -band 0x7FFF) -shl 16) -bor [int][BitConverter]::ToUInt16($Buf, [int]$p); $p += 2
                    }
                    $blen = $clen * 2
                    if ($blen -le 524288 -and ($p + $blen) -le $Buf.Length) {
                        $strings[$i] = [System.Text.Encoding]::Unicode.GetString($Buf, [int]$p, $blen)
                    } else { $strings[$i] = "" }
                }
            }
        } elseif ($ctype -eq 0x0102 -and $null -ne $strings -and ($pos + 32) -le $Buf.Length) {
            $nameIdx   = Read-U32 $Buf ($pos + 20)
            $attrStart = [int][BitConverter]::ToUInt16($Buf, $pos + 24)
            $attrSize  = [int][BitConverter]::ToUInt16($Buf, $pos + 26)
            $attrCnt   = [int][BitConverter]::ToUInt16($Buf, $pos + 28)
            if ($attrSize -lt 20 -or $attrCnt -gt 200) { break }
            if ($nameIdx -lt $strings.Length -and $strings[[int]$nameIdx] -eq "manifest") {
                [int]$ap = $pos + $chdr + $attrStart
                for ($j = 0; $j -lt $attrCnt; $j++) {
                    if (($ap + 20) -gt $Buf.Length) { break }
                    $nsIdx    = [BitConverter]::ToUInt32($Buf, $ap)
                    $anameIdx = Read-U32 $Buf ($ap + 4)
                    $atype    = $Buf[$ap + 15]
                    $adata    = Read-U32 $Buf ($ap + 16)
                    $ap += $attrSize
                    if ($nsIdx -eq $AXML_NO_NS -and $anameIdx -lt $strings.Length -and $strings[[int]$anameIdx] -eq "package" -and $atype -eq 0x03 -and $adata -lt $strings.Length) {
                        return $strings[[int]$adata]
                    }
                }
                return ""
            }
        }
        $pos += [int]$csize
    }
    return ""
}

function Verify-ApkSigningCertPin([string]$ApkPath, [string]$ExpectedPkg, [string]$ExpectedSha256) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ApkPath)
    try {
        $manifests = @($zip.Entries | Where-Object { $_.FullName -eq "AndroidManifest.xml" })
        if ($manifests.Count -ne 1) {
            throw "APK должен содержать ровно один AndroidManifest.xml"
        }
        if ($ExpectedPkg) {
            $ms = New-Object System.IO.MemoryStream
            $zs = $manifests[0].Open()
            try {
                $mbuf = New-Object byte[] 16384
                [int]$gotM = 0
                while (($r = $zs.Read($mbuf, 0, $mbuf.Length)) -gt 0) {
                    $take = [Math]::Min($r, 524288 - $gotM)
                    if ($take -gt 0) { $ms.Write($mbuf, 0, $take); $gotM += $take }
                    if ($gotM -ge 524288) { break }
                }
            } finally {
                $zs.Dispose()
            }
            $gotPkg = Parse-AxmlPackage $ms.ToArray()
            $ms.Dispose()
            if ($gotPkg -ne $ExpectedPkg) {
                throw "Неверный пакет APK: '$gotPkg' (ожидался '$ExpectedPkg')"
            }
        }
    } finally {
        $zip.Dispose()
    }

    $fs = [System.IO.File]::OpenRead($ApkPath)
    try {
        $size = $fs.Length
        $tailLen = [int][Math]::Min($size, [long]65557)
        $tail = New-Object byte[] $tailLen
        $fs.Position = $size - $tailLen
        Read-Exact $fs $tail $tailLen

        $eocd = -1
        for ($i = $tailLen - 22; $i -ge 0; $i--) {
            if ($tail[$i] -eq 0x50 -and $tail[$i+1] -eq 0x4B -and $tail[$i+2] -eq 0x05 -and $tail[$i+3] -eq 0x06) {
                $clen = [BitConverter]::ToUInt16($tail, $i + 20)
                if (($i + 22 + $clen) -eq $tailLen) { $eocd = $i; break }
            }
        }
        if ($eocd -lt 0) { throw "Не найден ZIP EOCD в APK" }
        if ($eocd -ge 20 -and $tail[$eocd-20] -eq 0x50 -and $tail[$eocd-19] -eq 0x4B -and $tail[$eocd-18] -eq 0x06 -and $tail[$eocd-17] -eq 0x07) {
            throw "ZIP64 APK не поддерживается"
        }

        $cdSize   = Read-U32 $tail ($eocd + 12)
        $cdOffset = Read-U32 $tail ($eocd + 16)
        $eocdFileOffset = ($size - $tailLen) + $eocd
        if ($cdOffset -lt 32 -or $cdOffset -gt $size -or ($cdOffset + $cdSize) -ne $eocdFileOffset) {
            throw "Некорректный APK Central Directory"
        }

        $footer = New-Object byte[] 24
        $fs.Position = $cdOffset - 24
        Read-Exact $fs $footer 24
        $magic = [System.Text.Encoding]::ASCII.GetString($footer, 8, 16)
        if ($magic -ne "APK Sig Block 42") { throw "APK не содержит подпись v2/v3" }

        $blockSize = [BitConverter]::ToInt64($footer, 0)
        if ($blockSize -lt 24 -or $blockSize -gt 4194304 -or ($cdOffset - $blockSize - 8) -lt 0) {
            throw "Некорректный размер APK Signing Block"
        }

        $block = New-Object byte[] ($blockSize + 8)
        $fs.Position = $cdOffset - $blockSize - 8
        Read-Exact $fs $block ($blockSize + 8)
        if ([BitConverter]::ToInt64($block, 0) -ne $blockSize) { throw "Повреждён APK Signing Block" }

        $sha = [System.Security.Cryptography.SHA256]::Create()
        try {
            $v2Blocks = 0
            $v3Blocks = 0
            [long]$pos = 8
            [long]$end = $block.Length - 24
            while (($pos + 12) -le $end) {
                $pairLen = [BitConverter]::ToInt64($block, [int]$pos)
                $pos += 8
                if ($pairLen -lt 4 -or $pairLen -gt ($end - $pos)) { throw "Повреждён APK Signing Block" }
                $id = [BitConverter]::ToUInt32($block, [int]$pos)
                [long]$valStart = $pos + 4
                [long]$valEnd   = $pos + $pairLen
                $pos += $pairLen

                if ($id -eq $V31_ID) { throw "Неподдерживаемая схема подписи APK v3.1" }
                if ($id -ne $V2_ID -and $id -ne $V3_ID) { continue }
                if ($id -eq $V2_ID) { $v2Blocks++ } else { $v3Blocks++ }

                if (($valStart + 4) -gt $valEnd) { throw "Пустой блок подписантов APK" }
                $signersLen = Read-U32 $block ([int]$valStart)
                [long]$sp = $valStart + 4
                [long]$signersEnd = $sp + $signersLen
                if ($signersLen -le 0 -or $signersEnd -gt $valEnd) { throw "Повреждён список подписантов APK" }

                $signerCount = 0
                while ($sp -lt $signersEnd) {
                    if (($sp + 4) -gt $signersEnd) { throw "Повреждён signer в APK" }
                    $signerLen = Read-U32 $block ([int]$sp)
                    [long]$sStart = $sp + 4
                    [long]$sEnd   = $sStart + $signerLen
                    if ($signerLen -le 0 -or $sEnd -gt $signersEnd) { throw "Повреждён signer в APK" }
                    $sp = $sEnd

                    if (($sStart + 4) -gt $sEnd) { throw "Некорректный signed_data" }
                    $sdLen = Read-U32 $block ([int]$sStart)
                    [long]$sdStart = $sStart + 4
                    [long]$sdEnd   = $sdStart + $sdLen
                    if ($sdLen -le 0 -or $sdEnd -gt $sEnd) { throw "Некорректный signed_data" }

                    if (($sdStart + 4) -gt $sdEnd) { throw "Отсутствуют digests" }
                    $digLen = Read-U32 $block ([int]$sdStart)
                    [long]$certsFieldPos = $sdStart + 4 + $digLen
                    if (($certsFieldPos + 4) -gt $sdEnd) { throw "Отсутствуют сертификаты в APK" }
                    $certsLen = Read-U32 $block ([int]$certsFieldPos)
                    [long]$c0Pos = $certsFieldPos + 4
                    [long]$certsEnd = $c0Pos + $certsLen
                    if ($certsLen -le 4 -or $certsEnd -gt $sdEnd) { throw "Отсутствуют сертификаты в APK" }
                    $c0Len = Read-U32 $block ([int]$c0Pos)
                    [long]$c0Start = $c0Pos + 4
                    if ($c0Len -le 0 -or ($c0Start + $c0Len) -gt $certsEnd) { throw "Некорректный cert[0] в APK" }

                    $cert0Bytes = New-Object byte[] ([int]$c0Len)
                    [Array]::Copy($block, [int]$c0Start, $cert0Bytes, 0, [int]$c0Len)
                    $hashHex = ([BitConverter]::ToString($sha.ComputeHash($cert0Bytes)) -replace "-", "").ToLowerInvariant()
                    if ($hashHex -ne $ExpectedSha256.ToLowerInvariant()) {
                        throw "Сертификат подписи APK не совпадает с доверенным ($hashHex)"
                    }

                    [long]$sigPos = $sdEnd
                    if ($id -eq $V3_ID) {
                        if (($sigPos + 8) -gt $sEnd -or ($certsEnd + 8) -gt $sdEnd) {
                            throw "Усечённый v3 signer/signed_data в APK"
                        }
                        $sMin  = Read-U32 $block ([int]$sigPos)
                        $sMax  = Read-U32 $block ([int]($sigPos + 4))
                        $sdMin = Read-U32 $block ([int]$certsEnd)
                        $sdMax = Read-U32 $block ([int]($certsEnd + 4))
                        if ($sMin -gt $sMax -or $sMin -ne $sdMin -or $sMax -ne $sdMax) {
                            throw "Несовпадение minSDK/maxSDK в подписи APK v3"
                        }
                        $sigPos += 8
                    }
                    if (($sigPos + 4) -gt $sEnd) { throw "Отсутствует блок подписей APK" }
                    $sigsLen = Read-U32 $block ([int]$sigPos)
                    [long]$pkPos = $sigPos + 4 + $sigsLen
                    if (($pkPos + 4) -gt $sEnd) { throw "Отсутствует public_key подписанта APK" }
                    $pkLen = Read-U32 $block ([int]$pkPos)
                    [long]$pkStart = $pkPos + 4
                    if ($pkLen -le 0 -or ($pkStart + $pkLen) -gt $sEnd) { throw "Некорректный public_key подписанта APK" }

                    $pkBytes = New-Object byte[] ([int]$pkLen)
                    [Array]::Copy($block, [int]$pkStart, $pkBytes, 0, [int]$pkLen)
                    $spkiBytes = Get-CertSpki $cert0Bytes
                    if ($pkBytes.Length -ne $spkiBytes.Length) {
                        throw "Ключ подписанта APK не совпадает с SubjectPublicKeyInfo cert[0]"
                    }
                    for ($k = 0; $k -lt $pkBytes.Length; $k++) {
                        if ($pkBytes[$k] -ne $spkiBytes[$k]) {
                            throw "Ключ подписанта APK не совпадает с SubjectPublicKeyInfo cert[0]"
                        }
                    }
                    $signerCount++
                }
                if ($signerCount -eq 0) { throw "Нет подписантов в блоке подписи APK" }
            }
            if ($v2Blocks -ne 1 -or $v3Blocks -gt 1) {
                throw "Недопустимая структура блоков подписи APK (v2=$v2Blocks, v3=$v3Blocks)"
            }
        } finally {
            $sha.Dispose()
        }
    } finally {
        $fs.Dispose()
    }
}

function Test-PrivateTarget([string]$Raw) {
    $s = $Raw.Trim()
    if (-not $s) { return $null }
    $hostPart = $s
    [int]$port = 5555
    if ($s.Contains(":")) {
        $parts = $s.Split(":")
        if ($parts.Count -ne 2) { return $null }
        $hostPart = $parts[0].Trim()
        if ($parts[1].Trim() -notmatch '^\d{1,5}$') { return $null }
        $port = [int]$parts[1].Trim()
    }
    if ($port -lt 1 -or $port -gt 65535) { return $null }
    $ipObj = $null
    if (-not [System.Net.IPAddress]::TryParse($hostPart, [ref]$ipObj)) { return $null }
    if ($ipObj.AddressFamily -ne [System.Net.Sockets.AddressFamily]::InterNetwork) { return $null }
    $b = $ipObj.GetAddressBytes()
    $isPrivate = ($b[0] -eq 10) -or ($b[0] -eq 192 -and $b[1] -eq 168) -or ($b[0] -eq 172 -and $b[1] -ge 16 -and $b[1] -le 31)
    if (-not $isPrivate) { return $null }
    return "$($ipObj.ToString()):$port"
}

function Find-WatchAdb {
    Write-Host "Ищу часы с включённой «Отладкой по Wi-Fi» в локальной сети..." -ForegroundColor Cyan
    Write-Host "(Экран часов должен быть включён, а VPN — временно выключен)" -ForegroundColor DarkGray

    $prefixes = New-Object System.Collections.Generic.HashSet[string]
    try {
        $ips = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue | Where-Object {
            $_.AddressState -eq 'Preferred' -and
            $_.IPAddress -match '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)' -and
            $_.InterfaceAlias -notmatch 'Virtual|Hyper-V|WSL|vEthernet|Loopback|VPN|WireGuard|Tailscale|ZeroTier|TAP|TUN|Docker|VMware|VirtualBox|Amnezia|Outline|sing-box|Clash|wintun'
        }
        foreach ($ip in $ips) {
            $parts = $ip.IPAddress.Split('.')
            [void]$prefixes.Add("$($parts[0]).$($parts[1]).$($parts[2])")
        }
    } catch {}
    if ($prefixes.Count -eq 0) {
        [void]$prefixes.Add("192.168.1")
        [void]$prefixes.Add("192.168.0")
    }

    # ADB CNXN packet for "host::\0": checksum = sum(104,111,115,116,58,58,0) = 562 = 0x0232
    $cnxn = [byte[]](
        0x43,0x4E,0x58,0x4E, 0x00,0x00,0x00,0x01, 0x00,0x10,0x00,0x00,
        0x07,0x00,0x00,0x00, 0x32,0x02,0x00,0x00, 0xBC,0xB1,0xA7,0xB1,
        0x68,0x6F,0x73,0x74, 0x3A,0x3A,0x00
    )

    $pool = [RunspaceFactory]::CreateRunspacePool(1, 64)
    $pool.Open()
    $jobs = New-Object System.Collections.Generic.List[object]
    $probeScript = {
        param($TargetIp, $Packet)
        $client = $null
        try {
            $client = New-Object System.Net.Sockets.TcpClient
            $ar = $client.BeginConnect($TargetIp, 5555, $null, $null)
            if (-not $ar.AsyncWaitHandle.WaitOne(550, $false)) { return $null }
            $client.EndConnect($ar)
            $stream = $client.GetStream()
            $stream.ReadTimeout = 550
            $stream.WriteTimeout = 550
            $stream.Write($Packet, 0, $Packet.Length)
            $buf = New-Object byte[] 4
            $read = 0
            while ($read -lt 4) {
                $n = $stream.Read($buf, $read, 4 - $read)
                if ($n -le 0) { break }
                $read += $n
            }
            if ($read -eq 4) {
                $hdr = [System.Text.Encoding]::ASCII.GetString($buf)
                if ($hdr -eq "CNXN" -or $hdr -eq "AUTH") { return "${TargetIp}:5555" }
            }
        } catch {
            return $null
        } finally {
            if ($client) { try { $client.Close() } catch {} }
        }
        return $null
    }

    try {
        foreach ($pfx in $prefixes) {
            for ($i = 1; $i -le 254; $i++) {
                $ps = [PowerShell]::Create()
                $ps.RunspacePool = $pool
                [void]$ps.AddScript($probeScript).AddArgument("$pfx.$i").AddArgument($cnxn)
                $jobs.Add(@{ PS = $ps; Handle = $ps.BeginInvoke() })
            }
        }
        $found = New-Object System.Collections.Generic.List[string]
        foreach ($j in $jobs) {
            try {
                $res = $j.PS.EndInvoke($j.Handle)
                if ($res -and $res.Count -gt 0 -and $res[0]) { $found.Add([string]$res[0]) }
            } catch {} finally {
                $j.PS.Dispose()
            }
        }
        return ,$found.ToArray()
    } finally {
        $pool.Close()
        $pool.Dispose()
    }
}

function Invoke-Adb([string]$AdbExe, [string[]]$AdbArgs) {
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $lines = & $AdbExe @AdbArgs 2>&1 | ForEach-Object { $_.ToString() }
        $exitCode = $LASTEXITCODE
        return @{
            Output   = ($lines -join "`n")
            ExitCode = $exitCode
        }
    } finally {
        $ErrorActionPreference = $prevEap
    }
}

function Extract-PlatformToolsAdb([string]$ZipPath, [string]$OutDir) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [void](New-Item -ItemType Directory -Path $OutDir)
    $rootFull = ([System.IO.Path]::GetFullPath($OutDir)).TrimEnd('\') + '\'
    $want = @("platform-tools/adb.exe", "platform-tools/AdbWinApi.dll", "platform-tools/AdbWinUsbApi.dll")
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
    try {
        foreach ($entry in $zip.Entries) {
            $norm = $entry.FullName -replace '\\', '/'
            if ($want -notcontains $norm) { continue }
            $leaf = [System.IO.Path]::GetFileName($norm)
            $dest = [System.IO.Path]::GetFullPath((Join-Path $OutDir $leaf))
            if (-not $dest.StartsWith($rootFull, [System.StringComparison]::OrdinalIgnoreCase)) {
                throw "Небезопасный путь в архиве platform-tools: $norm"
            }
            $zs = $entry.Open()
            $fs = [System.IO.File]::Create($dest)
            try { $zs.CopyTo($fs) } finally { $fs.Dispose(); $zs.Dispose() }
        }
    } finally {
        $zip.Dispose()
    }
    $adbPath = Join-Path $OutDir "adb.exe"
    if (-not (Test-Path $adbPath)) { throw "Не найден adb.exe в архиве platform-tools" }
    return $adbPath
}

Write-Host ""
Write-Host "=== M-Кошелёк + Mir Pay (установщик для Windows, $RELEASE_TAG) ===" -ForegroundColor Green

# Fast path: если на ПК установлен настоящий Python 3.8+, используем единый проверенный скрипт
$pyInfo = Find-RealPython
if ($pyInfo) {
    $tmpPy = Join-Path ([System.IO.Path]::GetTempPath()) ("mwallet-install-" + [Guid]::NewGuid().ToString("N") + ".py")
    try {
        Write-Host "Загрузка установщика (Python)..." -ForegroundColor Cyan
        Invoke-SafeDownload -Url $PY_URL -OutFile $tmpPy -MaxBytes 524288
        $gotHash = (Get-FileHash -Path $tmpPy -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($gotHash -ne $PY_SHA256) {
            throw "Контрольная сумма скрипта не совпала ($gotHash)"
        }
        $env:PYTHONUTF8 = "1"
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            & $pyInfo.Exe @($pyInfo.Args) $tmpPy
        } finally {
            $ErrorActionPreference = $prevEap
        }
        return
    } finally {
        if (Test-Path $tmpPy) { Remove-Item -Path $tmpPy -Force -ErrorAction SilentlyContinue }
    }
}

# Автономный режим без Python: временный официальный Google platform-tools + проверка подписей APK v2/v3
Write-Host "1) Huawei Watch 3 / 4 (HarmonyOS + M-Кошелёк)"
Write-Host "2) Wear OS 2 / 3 (M-Кошелёк + Mir Pay для часов, IP:5555)"
$choice = ""
while ($choice -ne "1" -and $choice -ne "2") {
    $rawChoice = Read-Host "Выберите режим [1]"
    if ([string]::IsNullOrWhiteSpace($rawChoice)) { $choice = "1" } else { $choice = $rawChoice.Trim() }
}

$wearWallet = $true
if ($choice -eq "2") {
    $ans = Read-Host "Установить M-Кошелёк (скидочные карты + 14 дизайнов)? [Y/n]"
    if ($ans -and $ans.Trim().ToLowerInvariant() -in @("n","no","н","нет")) { $wearWallet = $false }
}

$target = ""
while (-not $target) {
    $raw = Read-Host "Введите IP:ПОРТ часов (или Enter для автопоиска)"
    if ($raw -and $raw.Trim()) {
        $checked = Test-PrivateTarget $raw
        if (-not $checked) {
            Write-Host "Разрешены только локальные IP (192.168.x.x, 10.x.x.x, 172.16-31.x.x) и порт 1-65535." -ForegroundColor Yellow
            continue
        }
        $target = $checked
        break
    }
    $found = @(Find-WatchAdb)
    if ($found.Count -eq 0) {
        Write-Host "Часы не найдены. Проверьте:" -ForegroundColor Yellow
        Write-Host "  1) экран часов включён (не погас);"
        Write-Host "  2) VPN на компьютере временно выключен;"
        Write-Host "  3) часы и ПК в одной сети Wi-Fi, и включена «Отладка по Wi-Fi»."
        $retry = Read-Host "Нажмите Enter для повторного поиска, введите IP:ПОРТ вручную или q для выхода"
        if ($retry -and $retry.Trim().ToLowerInvariant() -eq "q") { return }
        if ($retry -and $retry.Trim()) {
            $checked = Test-PrivateTarget $retry
            if (-not $checked) {
                Write-Host "Некорректный адрес." -ForegroundColor Yellow
                continue
            }
            $target = $checked
        }
    } elseif ($found.Count -eq 1) {
        $target = $found[0]
        Write-Host "✓ Найдены часы: $target" -ForegroundColor Green
    } else {
        Write-Host "Найдено несколько устройств:"
        for ($idx = 0; $idx -lt $found.Count; $idx++) { Write-Host "  $($idx + 1)) $($found[$idx])" }
        while (-not $target) {
            $pick = Read-Host "Выберите номер [1]"
            if ([string]::IsNullOrWhiteSpace($pick)) { $pick = "1" }
            if ($pick -match '^\d+$' -and [int]$pick -ge 1 -and [int]$pick -le $found.Count) {
                $target = $found[[int]$pick - 1]
            }
        }
    }
}

$tmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ("mwallet-adb-" + [Guid]::NewGuid().ToString("N"))
[void](New-Item -ItemType Directory -Path $tmpDir)
$adb = $null
$usingTempAdb = $false
$hwPkgDisabled = $false

try {
    $sysAdb = Get-Command adb -ErrorAction SilentlyContinue
    if ($sysAdb) {
        $adb = $sysAdb.Source
    } else {
        Write-Host "Скачиваю временный официальный Google ADB (platform-tools r37.0.4)..." -ForegroundColor Cyan
        $ptZip = Join-Path $tmpDir "platform-tools.zip"
        Invoke-SafeDownload -Url $PT_URL -OutFile $ptZip -MaxBytes 31457280 -TimeoutMs 30000
        $ptHash = (Get-FileHash -Path $ptZip -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($ptHash -ne $PT_SHA256) {
            throw "Контрольная сумма platform-tools не совпала ($ptHash)"
        }
        $adb = Extract-PlatformToolsAdb -ZipPath $ptZip -OutDir (Join-Path $tmpDir "pt")
        $usingTempAdb = $true
    }

    function Download-And-Install([string]$Label, [string]$Url, [string]$ExpectedPkg, [string]$Pin, [string]$ReplacePkg, [bool]$HwWorkaround) {
        $apk = Join-Path $tmpDir ("pkg-" + [Guid]::NewGuid().ToString("N") + ".apk")
        Write-Host "Скачиваю $Label..." -ForegroundColor Cyan
        Invoke-SafeDownload -Url $Url -OutFile $apk -MaxBytes 209715200 -TimeoutMs 30000
        Write-Host "Проверяю пакет и цифровую подпись APK v2/v3 ($Label)..."
        Verify-ApkSigningCertPin -ApkPath $apk -ExpectedPkg $ExpectedPkg -ExpectedSha256 $Pin
        Write-Host "Устанавливаю $Label на часы..."

        $res = Invoke-Adb $adb @("-s", $target, "install", "-r", $apk)
        $out = $res.Output
        $didDisable = $false
        try {
            if ($HwWorkaround -and $out -notmatch "Success") {
                [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "disable-user", "--user", "0", "com.android.packageinstaller"))
                $didDisable = $true
                $script:hwPkgDisabled = $true
                $res = Invoke-Adb $adb @("-s", $target, "install", "-r", $apk)
                $out = $res.Output
            }
            if ($ReplacePkg -and $out -match "INSTALL_FAILED_UPDATE_INCOMPATIBLE") {
                Write-Host "Обновляем подпись $Label (карты Mir Pay не затрагиваются)..."
                [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "uninstall", $ReplacePkg))
                $res = Invoke-Adb $adb @("-s", $target, "install", "-r", $apk)
                $out = $res.Output
                if ($HwWorkaround -and -not $didDisable -and $out -notmatch "Success") {
                    [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "disable-user", "--user", "0", "com.android.packageinstaller"))
                    $didDisable = $true
                    $script:hwPkgDisabled = $true
                    $res = Invoke-Adb $adb @("-s", $target, "install", "-r", $apk)
                    $out = $res.Output
                }
            }
        } finally {
            if ($didDisable) {
                try { [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "enable", "com.android.packageinstaller")) } catch {}
                $script:hwPkgDisabled = $false
            }
        }
        if ($out -notmatch "Success") { throw "Ошибка установки ${Label}: $out" }
        Write-Host "✓ $Label установлен!" -ForegroundColor Green
    }

    Write-Host "Подключение к $target... Подтвердите запрос отладки на экране часов («Всегда разрешать» → ОК)." -ForegroundColor Cyan
    $conn = Invoke-Adb $adb @("connect", $target)
    if ($conn.Output -match "unable to connect|cannot connect|failed to connect") {
        throw "Не удалось подключиться к $target ($($conn.Output.Trim())). Проверьте, что экран часов включён и VPN выключен."
    }

    $connected = $false
    for ($w = 0; $w -lt 90; $w++) {
        $st = Invoke-Adb $adb @("-s", $target, "get-state")
        if ($st.ExitCode -eq 0 -and $st.Output.Trim() -eq "device") {
            $connected = $true
            break
        }
        Start-Sleep -Seconds 1
    }
    if (-not $connected) {
        throw "Истекло время ожидания подтверждения отладки на часах (90 сек)."
    }

    $modelRes = Invoke-Adb $adb @("-s", $target, "shell", "getprop", "ro.product.model")
    Write-Host "Подключено! Модель: $($modelRes.Output.Trim())" -ForegroundColor Green

    $walletRel = Get-LatestWalletRelease

    if ($choice -eq "2") {
        if ($wearWallet) {
            Download-And-Install "M-Кошелёк $($walletRel.Tag)" $walletRel.Url "ru.hw3.mirpaywallet" $PIN_WALLET "ru.hw3.mirpaywallet" $false
            $pRes = Invoke-Adb $adb @("-s", $target, "shell", "cmd", "appops", "set", "ru.hw3.mirpaywallet", "REQUEST_INSTALL_PACKAGES", "allow")
            if ($pRes.Output -match "Exception|Error|Unknown") {
                $pRes = Invoke-Adb $adb @("-s", $target, "shell", "appops", "set", "ru.hw3.mirpaywallet", "REQUEST_INSTALL_PACKAGES", "allow")
            }
            if ($pRes.Output -match "Exception|Error") {
                Write-Host "ℹ Право на обновления запросится при первом обновлении на часах."
            } else {
                Write-Host "✓ Разрешены обновления из M-Кошелька." -ForegroundColor Green
            }
        }
        Download-And-Install "Mir Pay для часов" $MIRPAY_WR "ru.nspk.mirpay.wear" $PIN_MIRPAY "" $false
        $nfc = (Invoke-Adb $adb @("-s", $target, "shell", "dumpsys", "nfc")).Output
        if ($nfc -match 'ru\.nspk\.mirpay\.wear/[A-Za-z0-9._$]+') {
            $hce = $Matches[0]
            [void](Invoke-Adb $adb @("-s", $target, "shell", "settings put secure nfc_payment_default_component '$hce'"))
            [void](Invoke-Adb $adb @("-s", $target, "shell", "settings put secure nfc_payment_foreground 0"))
            Write-Host "✓ Основной NFC назначен: $hce" -ForegroundColor Green
        }
        $bRes = Invoke-Adb $adb @("-s", $target, "shell", "cmd", "appops", "set", "ru.nspk.mirpay.wear", "RUN_ANY_IN_BACKGROUND", "ignore")
        if ($bRes.Output -match "Unknown|Error|Exception") {
            Write-Host "ℹ Фикс RUN_ANY_IN_BACKGROUND не поддерживается на этой версии Wear OS (не критично)."
        } else {
            Write-Host "✓ Применён фикс батареи Wear OS." -ForegroundColor Green
        }
        Write-Host ""
        Write-Host "ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi»." -ForegroundColor Green
    } else {
        Download-And-Install "M-Кошелёк $($walletRel.Tag)" $walletRel.Url "ru.hw3.mirpaywallet" $PIN_WALLET "ru.hw3.mirpaywallet" $true
        Write-Host "Выдача прав M-Кошельку (DPI, системные службы, обновления)..."
        [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "enable", "com.android.packageinstaller"))
        [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "enable", "com.huawei.hwid"))
        [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "grant", "ru.hw3.mirpaywallet", "android.permission.WRITE_SECURE_SETTINGS"))
        [void](Invoke-Adb $adb @("-s", $target, "shell", "settings", "put", "global", "hidden_api_policy", "1"))
        [void](Invoke-Adb $adb @("-s", $target, "shell", "appops", "set", "ru.hw3.mirpaywallet", "REQUEST_INSTALL_PACKAGES", "allow"))
        Write-Host "✓ Права для M-Кошелька применены!" -ForegroundColor Green

        try {
            Download-And-Install "Mir Pay (НСПК)" $MIRPAY_PH "ru.nspk.mirpay" $PIN_MIRPAY "" $true
        } catch {
            Write-Host "ℹ M-Кошелёк уже установлен и настроен — Mir Pay можно доустановить прямо с часов или повторить установку." -ForegroundColor Yellow
            throw
        }

        Write-Host "Настройка Mir Pay (NFC, фон и отключение камеры)..."
        [void](Invoke-Adb $adb @("-s", $target, "shell", "dumpsys", "deviceidle", "whitelist", "+ru.nspk.mirpay"))
        [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "revoke", "ru.nspk.mirpay", "android.permission.CAMERA"))
        [void](Invoke-Adb $adb @("-s", $target, "shell", "appops", "set", "ru.nspk.mirpay", "CAMERA", "deny"))
        $nfc = (Invoke-Adb $adb @("-s", $target, "shell", "dumpsys", "nfc")).Output
        if ($nfc -match 'ru\.nspk\.mirpay/[A-Za-z0-9._$]+') {
            $hce = $Matches[0]
            [void](Invoke-Adb $adb @("-s", $target, "shell", "settings put secure nfc_payment_default_component '$hce'"))
            [void](Invoke-Adb $adb @("-s", $target, "shell", "settings put secure nfc_payment_foreground 0"))
            Write-Host "✓ Основной NFC назначен: $hce" -ForegroundColor Green
        }
        Write-Host ""
        Write-Host "ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту." -ForegroundColor Green
        Write-Host "Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах."
    }
} finally {
    if ($hwPkgDisabled -and $adb -and $target) {
        try { [void](Invoke-Adb $adb @("-s", $target, "shell", "pm", "enable", "com.android.packageinstaller")) } catch {}
    }
    if ($usingTempAdb -and $adb) {
        try { [void](Invoke-Adb $adb @("kill-server")) } catch {}
        Start-Sleep -Milliseconds 350
    }
    if (Test-Path $tmpDir) { Remove-Item -Path $tmpDir -Recurse -Force -ErrorAction SilentlyContinue }
}
