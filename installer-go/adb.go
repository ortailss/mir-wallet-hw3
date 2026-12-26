package main

import (
	"bytes"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/base64"
	"encoding/binary"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const (
	cmdCNXN = 0x4e584e43
	cmdAUTH = 0x48545541
	cmdOPEN = 0x4e45504f
	cmdOKAY = 0x59414b4f
	cmdCLSE = 0x45534c43
	cmdWRTE = 0x45545257
	cmdSTLS = 0x534c5453

	authToken        = 1
	authSignature    = 2
	authRSAPublicKey = 3

	adbVersion = 0x01000000
	adbMaxData = 65536
)

type adbPacket struct {
	cmd  uint32
	arg0 uint32
	arg1 uint32
	data []byte
}

type ADBClient struct {
	conn    net.Conn
	key     *rsa.PrivateKey
	maxData uint32
	nextID  uint32
}

func validatePrivateTarget(raw string) (string, error) {
	addr := strings.TrimSpace(raw)
	if addr == "" {
		return "", errors.New("укажите IP-адрес часов")
	}
	host, portStr := addr, "5555"
	if strings.Contains(addr, ":") {
		h, p, err := net.SplitHostPort(addr)
		if err != nil {
			return "", errors.New("неверный формат адреса (нужно IP:ПОРТ, например 192.168.1.42:5555)")
		}
		host, portStr = h, p
	}
	ip := net.ParseIP(host)
	if ip == nil {
		return "", errors.New("укажите числовой IPv4-адрес часов в локальной сети")
	}
	v4 := ip.To4()
	if v4 == nil || !isPrivateLAN(v4) {
		return "", errors.New("разрешены только локальные IP-адреса (192.168.x.x, 10.x.x.x, 172.16-31.x.x)")
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port < 1 || port > 65535 {
		return "", errors.New("некорректный порт (допустимо 1–65535)")
	}
	return fmt.Sprintf("%s:%d", v4.String(), port), nil
}

func loadOrCreateADBKey() (*rsa.PrivateKey, error) {
	cfgDir, err := os.UserConfigDir()
	if err != nil {
		home, herr := os.UserHomeDir()
		if herr != nil {
			return nil, fmt.Errorf("не найден домашний каталог для ключа ADB: %w", err)
		}
		cfgDir = home
	}
	dir := filepath.Join(cfgDir, "mir-wallet-installer")
	if err := os.MkdirAll(dir, 0700); err != nil {
		return nil, err
	}
	keyPath := filepath.Join(dir, "adbkey.pem")

	if raw, err := os.ReadFile(keyPath); err == nil {
		block, _ := pem.Decode(raw)
		if block != nil {
			if k, err := x509.ParsePKCS1PrivateKey(block.Bytes); err == nil {
				return k, nil
			}
		}
	}

	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		return nil, err
	}
	pemBytes := pem.EncodeToMemory(&pem.Block{
		Type:  "RSA PRIVATE KEY",
		Bytes: x509.MarshalPKCS1PrivateKey(key),
	})
	if err := os.WriteFile(keyPath, pemBytes, 0600); err != nil {
		return nil, fmt.Errorf("не удалось сохранить ключ ADB: %w", err)
	}
	return key, nil
}

func encodeADBPublicKey(pub *rsa.PublicKey) ([]byte, error) {
	const words = 64
	n := new(big.Int).Set(pub.N)
	if n.BitLen() != 2048 {
		return nil, fmt.Errorf("expected 2048-bit RSA key, got %d", n.BitLen())
	}

	r32 := new(big.Int).Lsh(big.NewInt(1), 32)
	n0 := new(big.Int).Mod(n, r32)
	n0invBig := new(big.Int).ModInverse(n0, r32)
	if n0invBig == nil {
		return nil, errors.New("failed to invert n0")
	}
	n0inv := uint32(new(big.Int).Sub(r32, n0invBig).Uint64())

	r := new(big.Int).Lsh(big.NewInt(1), 2048)
	rr := new(big.Int).Mul(r, r)
	rr.Mod(rr, n)

	buf := new(bytes.Buffer)
	_ = binary.Write(buf, binary.LittleEndian, uint32(words))
	_ = binary.Write(buf, binary.LittleEndian, n0inv)

	writeWords := func(v *big.Int) {
		tmp := new(big.Int).Set(v)
		mask := new(big.Int).Sub(r32, big.NewInt(1))
		for i := 0; i < words; i++ {
			w := uint32(new(big.Int).And(tmp, mask).Uint64())
			_ = binary.Write(buf, binary.LittleEndian, w)
			tmp.Rsh(tmp, 32)
		}
	}
	writeWords(n)
	writeWords(rr)
	_ = binary.Write(buf, binary.LittleEndian, uint32(pub.E))

	b64 := base64.StdEncoding.EncodeToString(buf.Bytes())
	return []byte(b64 + " m-wallet-installer@pc\x00"), nil
}

func DialADB(rawAddr string, logFn func(string)) (*ADBClient, error) {
	addr, err := validatePrivateTarget(rawAddr)
	if err != nil {
		return nil, err
	}
	key, err := loadOrCreateADBKey()
	if err != nil {
		return nil, fmt.Errorf("ключ ADB: %w", err)
	}
	conn, err := net.DialTimeout("tcp", addr, 10*time.Second)
	if err != nil {
		return nil, fmt.Errorf("не удалось подключиться к %s: %w", addr, err)
	}

	c := &ADBClient{
		conn:    conn,
		key:     key,
		maxData: adbMaxData,
		nextID:  1,
	}

	if err := c.writePacket(cmdCNXN, adbVersion, adbMaxData, []byte("host::\x00")); err != nil {
		_ = conn.Close()
		return nil, err
	}

	sentSig := false
	sentPub := false
	for iter := 0; iter < 16; iter++ {
		timeout := 15 * time.Second
		if sentPub {
			timeout = 90 * time.Second
		}
		_ = conn.SetReadDeadline(time.Now().Add(timeout))
		pkt, err := c.readPacket()
		if err != nil {
			_ = conn.Close()
			if sentPub {
				return nil, fmt.Errorf("отладка не подтверждена на часах (%w)", err)
			}
			return nil, fmt.Errorf("ошибка рукопожатия ADB: %w", err)
		}

		switch pkt.cmd {
		case cmdCNXN:
			if pkt.arg1 > 0 && pkt.arg1 < c.maxData {
				c.maxData = pkt.arg1
			}
			_ = conn.SetReadDeadline(time.Time{})
			return c, nil

		case cmdSTLS:
			_ = conn.Close()
			return nil, errors.New("часы требуют ADB over TLS (Wear OS 4/5). Для Wear OS 4/5 установите официальный Mir Pay через WearPlay (см. инструкцию на сайте)")

		case cmdAUTH:
			if pkt.arg0 != authToken {
				_ = conn.Close()
				return nil, fmt.Errorf("неожиданный AUTH тип %d", pkt.arg0)
			}
			if len(pkt.data) != 20 {
				_ = conn.Close()
				return nil, errors.New("некорректная длина AUTH-токена от часов")
			}
			if !sentSig {
				sig, err := rsa.SignPKCS1v15(nil, c.key, crypto.SHA1, pkt.data)
				if err != nil {
					_ = conn.Close()
					return nil, err
				}
				sentSig = true
				if err := c.writePacket(cmdAUTH, authSignature, 0, sig); err != nil {
					_ = conn.Close()
					return nil, err
				}
			} else if !sentPub {
				pubData, err := encodeADBPublicKey(&c.key.PublicKey)
				if err != nil {
					_ = conn.Close()
					return nil, err
				}
				sentPub = true
				if logFn != nil {
					logFn("Подтвердите отладку на экране часов (поставьте галочку «Всегда разрешать» и нажмите ОК)...")
				}
				if err := c.writePacket(cmdAUTH, authRSAPublicKey, 0, pubData); err != nil {
					_ = conn.Close()
					return nil, err
				}
			} else {
				_ = conn.Close()
				return nil, errors.New("подключение отклонено на экране часов")
			}
		}
	}
	_ = conn.Close()
	return nil, errors.New("слишком много пакетов при рукопожатии ADB")
}

func (c *ADBClient) Close() error {
	if c.conn != nil {
		return c.conn.Close()
	}
	return nil
}

func checksum(data []byte) uint32 {
	var s uint32
	for _, b := range data {
		s += uint32(b)
	}
	return s
}

func (c *ADBClient) writePacket(cmd, arg0, arg1 uint32, data []byte) error {
	var hdr [24]byte
	binary.LittleEndian.PutUint32(hdr[0:4], cmd)
	binary.LittleEndian.PutUint32(hdr[4:8], arg0)
	binary.LittleEndian.PutUint32(hdr[8:12], arg1)
	binary.LittleEndian.PutUint32(hdr[12:16], uint32(len(data)))
	binary.LittleEndian.PutUint32(hdr[16:20], checksum(data))
	binary.LittleEndian.PutUint32(hdr[20:24], cmd^0xffffffff)
	if _, err := c.conn.Write(hdr[:]); err != nil {
		return err
	}
	if len(data) > 0 {
		if _, err := c.conn.Write(data); err != nil {
			return err
		}
	}
	return nil
}

func (c *ADBClient) readPacket() (*adbPacket, error) {
	var hdr [24]byte
	if _, err := io.ReadFull(c.conn, hdr[:]); err != nil {
		return nil, err
	}
	cmd := binary.LittleEndian.Uint32(hdr[0:4])
	arg0 := binary.LittleEndian.Uint32(hdr[4:8])
	arg1 := binary.LittleEndian.Uint32(hdr[8:12])
	dlen := binary.LittleEndian.Uint32(hdr[12:16])
	csum := binary.LittleEndian.Uint32(hdr[16:20])
	magic := binary.LittleEndian.Uint32(hdr[20:24])
	if magic != (cmd ^ 0xffffffff) {
		return nil, errors.New("повреждённый заголовок ADB")
	}
	var data []byte
	if dlen > 0 {
		if dlen > 4*1024*1024 {
			return nil, fmt.Errorf("слишком большой пакет ADB: %d", dlen)
		}
		data = make([]byte, dlen)
		if _, err := io.ReadFull(c.conn, data); err != nil {
			return nil, err
		}
		if csum != 0 && checksum(data) != csum {
			return nil, errors.New("несовпадение контрольной суммы пакета ADB")
		}
	}
	return &adbPacket{cmd: cmd, arg0: arg0, arg1: arg1, data: data}, nil
}

func (c *ADBClient) openStream(dest string) (uint32, uint32, error) {
	localID := c.nextID
	c.nextID++
	if err := c.writePacket(cmdOPEN, localID, 0, append([]byte(dest), 0)); err != nil {
		return 0, 0, err
	}
	for {
		pkt, err := c.readPacket()
		if err != nil {
			return 0, 0, err
		}
		if pkt.arg1 != localID {
			continue
		}
		if pkt.cmd == cmdOKAY {
			return localID, pkt.arg0, nil
		}
		if pkt.cmd == cmdCLSE {
			return 0, 0, fmt.Errorf("устройство отклонило поток %s", dest)
		}
	}
}

func (c *ADBClient) Shell(command string) (string, error) {
	_ = c.conn.SetDeadline(time.Now().Add(180 * time.Second))
	defer c.conn.SetDeadline(time.Time{})

	localID, remoteID, err := c.openStream("shell:" + command)
	if err != nil {
		return "", err
	}

	var out bytes.Buffer
	for {
		pkt, err := c.readPacket()
		if err != nil {
			return out.String(), err
		}
		if pkt.arg1 != localID {
			continue
		}
		switch pkt.cmd {
		case cmdWRTE:
			if out.Len()+len(pkt.data) > 4*1024*1024 {
				_ = c.writePacket(cmdCLSE, localID, remoteID, nil)
				return out.String(), errors.New("слишком большой вывод команды ADB")
			}
			out.Write(pkt.data)
			if err := c.writePacket(cmdOKAY, localID, remoteID, nil); err != nil {
				return out.String(), err
			}
		case cmdCLSE:
			_ = c.writePacket(cmdCLSE, localID, remoteID, nil)
			return strings.TrimSpace(out.String()), nil
		}
	}
}

func (c *ADBClient) writeSync(localID, remoteID uint32, payload []byte) error {
	if err := c.writePacket(cmdWRTE, localID, remoteID, payload); err != nil {
		return err
	}
	for {
		pkt, err := c.readPacket()
		if err != nil {
			return err
		}
		if pkt.arg1 != localID {
			continue
		}
		switch pkt.cmd {
		case cmdOKAY:
			return nil
		case cmdWRTE:
			_ = c.writePacket(cmdOKAY, localID, remoteID, nil)
			if len(pkt.data) >= 4 && string(pkt.data[:4]) == "FAIL" {
				msg := ""
				if len(pkt.data) > 8 {
					msg = string(pkt.data[8:])
				}
				return fmt.Errorf("ошибка записи на часы: %s", msg)
			}
		case cmdCLSE:
			return errors.New("sync-поток закрыт устройством")
		}
	}
}

func (c *ADBClient) PushStream(remotePath string, src io.Reader, totalBytes, maxBytes int64, progressFn func(loaded, total int64)) error {
	_ = c.conn.SetDeadline(time.Now().Add(360 * time.Second))
	defer c.conn.SetDeadline(time.Time{})

	localID, remoteID, err := c.openStream("sync:")
	if err != nil {
		return err
	}

	spec := remotePath + ",33188"
	sendHdr := make([]byte, 8+len(spec))
	copy(sendHdr[0:4], "SEND")
	binary.LittleEndian.PutUint32(sendHdr[4:8], uint32(len(spec)))
	copy(sendHdr[8:], spec)
	if err := c.writeSync(localID, remoteID, sendHdr); err != nil {
		return err
	}

	chunkSize := int(c.maxData) - 8
	if chunkSize > 32768 {
		chunkSize = 32768
	}
	if chunkSize < 1024 {
		chunkSize = 1024
	}

	readBuf := make([]byte, chunkSize)
	chunkBuf := make([]byte, 8+chunkSize)
	copy(chunkBuf[0:4], "DATA")

	var sent int64
	var lastReport int64
	var magic [4]byte
	magicRead := 0

	for {
		n, rerr := src.Read(readBuf)
		if n > 0 {
			if magicRead < 4 {
				take := 4 - magicRead
				if n < take {
					take = n
				}
				copy(magic[magicRead:magicRead+take], readBuf[:take])
				magicRead += take
				if magicRead == 4 && (magic[0] != 0x50 || magic[1] != 0x4b || magic[2] != 0x03 || magic[3] != 0x04) {
					return errors.New("загруженный файл не является корректным APK")
				}
			}
			sent += int64(n)
			if maxBytes > 0 && sent > maxBytes {
				return errors.New("превышен максимальный размер APK")
			}
			binary.LittleEndian.PutUint32(chunkBuf[4:8], uint32(n))
			copy(chunkBuf[8:8+n], readBuf[:n])
			if err := c.writeSync(localID, remoteID, chunkBuf[:8+n]); err != nil {
				return err
			}
			if progressFn != nil && (sent-lastReport >= 4*1024*1024 || (totalBytes > 0 && sent == totalBytes)) {
				lastReport = sent
				progressFn(sent, totalBytes)
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return rerr
		}
	}
	if magicRead < 4 {
		return errors.New("пустой или повреждённый APK")
	}
	if totalBytes > 0 && sent != totalBytes {
		return fmt.Errorf("передача прервана (%d из %d байт)", sent, totalBytes)
	}

	donePkt := make([]byte, 8)
	copy(donePkt[0:4], "DONE")
	binary.LittleEndian.PutUint32(donePkt[4:8], uint32(time.Now().Unix()))
	if err := c.writeSync(localID, remoteID, donePkt); err != nil {
		return err
	}

	for {
		pkt, err := c.readPacket()
		if err != nil {
			return err
		}
		if pkt.arg1 != localID {
			continue
		}
		if pkt.cmd == cmdWRTE {
			_ = c.writePacket(cmdOKAY, localID, remoteID, nil)
			if len(pkt.data) >= 4 && string(pkt.data[:4]) == "FAIL" {
				msg := ""
				if len(pkt.data) > 8 {
					msg = string(pkt.data[8:])
				}
				return fmt.Errorf("sync FAIL: %s", msg)
			}
			break
		}
		if pkt.cmd == cmdCLSE {
			break
		}
	}

	_ = c.writePacket(cmdCLSE, localID, remoteID, nil)
	return nil
}
