package relay

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"mime"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

const (
	pairingLifetime = 5 * time.Minute
	qrPrefix        = "setrelay:"
)

type invitation struct {
	hash    string
	expires time.Time
	device  string
}

type pairingCode struct {
	Version int    `json:"v"`
	Address string `json:"address"`
	CA      string `json:"ca_sha256"`
	Invite  string `json:"invite"`
}

type enrollment struct {
	mu      sync.Mutex
	dir     string
	devices map[string]bool
	invite  *invitation
	now     func() time.Time
}

func loadEnrollment(dataDir string, now func() time.Time) (*enrollment, error) {
	state, err := stateDir(dataDir)
	if err != nil {
		return nil, err
	}
	dir := filepath.Join(state, "devices")
	if err := os.Mkdir(dir, 0700); err != nil && !errors.Is(err, fs.ErrExist) {
		return nil, err
	}
	if err := syncDirectory(state); err != nil {
		return nil, err
	}
	files, err := os.ReadDir(dir)
	if err != nil {
		return nil, err
	}
	e := &enrollment{dir: dir, devices: make(map[string]bool), now: now}
	for _, file := range files {
		if hash, ok := strings.CutSuffix(file.Name(), ".device"); ok && digestRE.MatchString(hash) {
			if !file.Type().IsRegular() {
				return nil, fmt.Errorf("invalid paired device record: %s", file.Name())
			}
			e.devices[hash] = true
		}
	}
	return e, nil
}

func credentialHash(secret string) (string, bool) {
	if len(secret) != 43 {
		return "", false
	}
	raw, err := base64.RawURLEncoding.Strict().DecodeString(secret)
	if err != nil || len(raw) != 32 {
		return "", false
	}
	return digest(raw), true
}

func (e *enrollment) createCode(address string, ca []byte) (pairingCode, time.Time, error) {
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return pairingCode{}, time.Time{}, err
	}
	expires := e.now().Add(pairingLifetime)
	e.mu.Lock()
	e.invite = &invitation{hash: digest(raw), expires: expires}
	e.mu.Unlock()
	return pairingCode{Version: 1, Address: address, CA: digest(ca), Invite: base64.RawURLEncoding.EncodeToString(raw)}, expires, nil
}

func (e *enrollment) authorized(token string) bool {
	hash, valid := credentialHash(token)
	if !valid {
		return false
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.devices[hash]
}

func (e *enrollment) redeem(w http.ResponseWriter, r *http.Request, logError func(error)) {
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || mediaType != "application/json" {
		writeError(w, http.StatusUnsupportedMediaType, "content_type", "Use application/json")
		return
	}
	var request struct {
		Invite string `json:"invite"`
		Token  string `json:"device_token"`
	}
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1024))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&request); err != nil || decoder.Decode(new(any)) != io.EOF {
		writeError(w, http.StatusBadRequest, "invalid_json", "Expected a single pairing object")
		return
	}
	inviteHash, inviteOK := credentialHash(request.Invite)
	tokenHash, tokenOK := credentialHash(request.Token)
	if !inviteOK || !tokenOK || inviteHash == tokenHash {
		writeError(w, http.StatusBadRequest, "invalid_pairing", "Invalid pairing credentials")
		return
	}

	e.mu.Lock()
	defer e.mu.Unlock()
	if e.invite == nil || !e.now().Before(e.invite.expires) {
		writeError(w, http.StatusGone, "pairing_expired", "Start the server with --pair to get a new QR code")
		return
	}
	if subtle.ConstantTimeCompare([]byte(inviteHash), []byte(e.invite.hash)) != 1 {
		writeError(w, http.StatusUnauthorized, "invalid_invite", "This pairing code is invalid")
		return
	}
	if e.invite.device != "" && e.invite.device != tokenHash {
		writeError(w, http.StatusConflict, "invite_used", "This pairing code has already been used")
		return
	}
	e.invite.device = tokenHash
	if !e.devices[tokenHash] {
		path := filepath.Join(e.dir, tokenHash+".device")
		err := atomicCreate(path, nil, 0600)
		if errors.Is(err, fs.ErrExist) {
			// A preceding attempt may have created the record before directory sync failed.
			err = syncDirectory(e.dir)
		}
		if err != nil {
			logError(err)
			writeError(w, http.StatusInternalServerError, "pairing_save_error", "Could not save this pairing")
			return
		}
		e.devices[tokenHash] = true
	}
	w.WriteHeader(http.StatusNoContent)
}

func writePairingQR(out io.Writer, code pairingCode, expires time.Time) error {
	raw, err := json.Marshal(code)
	if err != nil {
		return err
	}
	qr, err := qrcode.New(qrPrefix+string(raw), qrcode.Medium)
	if err != nil {
		return err
	}
	var display strings.Builder
	fmt.Fprintf(&display, "Scan in SetRelay → Connection by %s\nServer address: %s\n\n", expires.Format(time.Kitchen), code.Address)
	bitmap := qr.Bitmap()
	for y := 0; y < len(bitmap); y += 2 {
		for x, upper := range bitmap[y] {
			lower := y+1 < len(bitmap) && bitmap[y+1][x]
			switch {
			case upper && lower:
				display.WriteString("\x1b[30;40m▀")
			case upper:
				display.WriteString("\x1b[30;107m▀")
			case lower:
				display.WriteString("\x1b[97;40m▀")
			default:
				display.WriteString("\x1b[97;107m▀")
			}
		}
		display.WriteString("\x1b[0m\n")
	}
	_, err = io.WriteString(out, display.String())
	return err
}

func advertisedAddress(listener *net.TCPAddr, override string) (string, error) {
	if override != "" {
		host, port, err := net.SplitHostPort(override)
		n, portErr := strconv.Atoi(port)
		if err != nil || portErr != nil || !validPairHost(host) || n < 1 || n > 65535 {
			return "", fmt.Errorf("--pair-address requires a phone-reachable HOST:PORT")
		}
		return net.JoinHostPort(host, strconv.Itoa(n)), nil
	}
	port := strconv.Itoa(listener.Port)
	if usableLANAddress(listener.IP) {
		return net.JoinHostPort(listener.IP.String(), port), nil
	}
	if !listener.IP.IsUnspecified() {
		return "", fmt.Errorf("provide a phone-reachable --pair-address for this listener")
	}
	interfaces, err := net.Interfaces()
	if err != nil {
		return "", err
	}
	var ipv4, ipv6 []string
	seen := make(map[string]bool)
	for _, iface := range interfaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			return "", err
		}
		for _, addr := range addrs {
			ip, _, err := net.ParseCIDR(addr.String())
			if err != nil || !usableLANAddress(ip) || seen[ip.String()] {
				continue
			}
			seen[ip.String()] = true
			if ip.To4() != nil {
				ipv4 = append(ipv4, net.JoinHostPort(ip.String(), port))
			} else {
				ipv6 = append(ipv6, net.JoinHostPort(ip.String(), port))
			}
		}
	}
	if len(ipv4) == 1 {
		return ipv4[0], nil
	}
	if len(ipv4) == 0 && len(ipv6) == 1 {
		return ipv6[0], nil
	}
	candidates := append(ipv4, ipv6...)
	if len(candidates) == 0 {
		return "", fmt.Errorf("no usable LAN address found; pass --pair-address HOST:PORT")
	}
	return "", fmt.Errorf("multiple LAN addresses found; pass --pair-address HOST:PORT (%s)", strings.Join(candidates, ", "))
}

func usableLANAddress(ip net.IP) bool {
	return ip.IsGlobalUnicast() && !ip.IsLoopback()
}

func validPairHost(host string) bool {
	if ip := net.ParseIP(host); ip != nil {
		return !ip.IsUnspecified() && !ip.IsMulticast()
	}
	if host == "" || len(host) > 253 {
		return false
	}
	for _, label := range strings.Split(strings.TrimSuffix(host, "."), ".") {
		if label == "" || len(label) > 63 || label[0] == '-' || label[len(label)-1] == '-' {
			return false
		}
		for _, c := range label {
			if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-') {
				return false
			}
		}
	}
	return true
}
