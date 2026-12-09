package relay

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io/fs"
	"math/big"
	"os"
	"path/filepath"
	"time"
)

const tlsName = "setrelay.internal"

type Pairing struct {
	SchemaVersion int    `json:"schema_version"`
	TLSName       string `json:"tls_name"`
	CAPEM         string `json:"ca_pem"`
	Token         string `json:"token"`
}

type credentials struct {
	Pairing
	KeyPEM string `json:"key_pem"`
}

func WritePairing(dir, output string) error {
	creds, err := loadCredentials(dir)
	if err != nil {
		return err
	}
	data, err := json.MarshalIndent(creds.Pairing, "", "  ")
	if err != nil {
		return err
	}
	return atomicCreate(output, append(data, '\n'), 0600)
}

func stateDir(dir string) (string, error) {
	state := filepath.Join(dir, ".setrelay")
	if err := os.MkdirAll(state, 0700); err != nil {
		return "", err
	}
	if err := atomicCreate(filepath.Join(state, ".gitignore"), []byte("*\n"), 0600); err != nil &&
		!errors.Is(err, fs.ErrExist) {
		return "", err
	}
	return state, nil
}

func loadCredentials(dir string) (credentials, error) {
	state, err := stateDir(dir)
	if err != nil {
		return credentials{}, err
	}
	path := filepath.Join(state, "identity.json")
	if creds, err := readCredentials(path); !errors.Is(err, fs.ErrNotExist) {
		return creds, err
	}
	lock, err := lockFile(filepath.Join(state, "identity.lock"))
	if err != nil {
		return credentials{}, err
	}
	defer lock.Close()
	if creds, err := readCredentials(path); !errors.Is(err, fs.ErrNotExist) {
		return creds, err
	}
	creds, err := newCredentials(time.Now())
	if err != nil {
		return credentials{}, err
	}
	data, err := json.MarshalIndent(creds, "", "  ")
	if err != nil {
		return credentials{}, err
	}
	return creds, atomicCreate(path, append(data, '\n'), 0600)
}

func readCredentials(path string) (credentials, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return credentials{}, err
	}
	var creds credentials
	if err := json.Unmarshal(data, &creds); err != nil {
		return credentials{}, err
	}
	token, err := base64.RawURLEncoding.DecodeString(creds.Token)
	if creds.SchemaVersion != SchemaVersion || creds.TLSName != tlsName || err != nil || len(token) != 32 {
		return credentials{}, fmt.Errorf("invalid server identity in %s", path)
	}
	return creds, nil
}

func newCredentials(now time.Time) (credentials, error) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return credentials{}, err
	}
	ca := &x509.Certificate{
		Subject:               pkix.Name{CommonName: "SetRelay local CA"},
		NotBefore:             now.Add(-5 * time.Minute),
		NotAfter:              now.AddDate(10, 0, 0),
		IsCA:                  true,
		BasicConstraintsValid: true,
		MaxPathLenZero:        true,
		KeyUsage:              x509.KeyUsageCertSign,
	}
	cert, err := makeCertificate(ca, ca, &key.PublicKey, key)
	if err != nil {
		return credentials{}, err
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return credentials{}, err
	}
	token := make([]byte, 32)
	if _, err := rand.Read(token); err != nil {
		return credentials{}, err
	}
	return credentials{
		Pairing: Pairing{
			SchemaVersion: SchemaVersion,
			TLSName:       tlsName,
			CAPEM:         cert,
			Token:         base64.RawURLEncoding.EncodeToString(token),
		},
		KeyPEM: string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
	}, nil
}

func (creds credentials) issueLeaf(now time.Time) (tls.Certificate, error) {
	pair, err := tls.X509KeyPair([]byte(creds.CAPEM), []byte(creds.KeyPEM))
	if err != nil {
		return tls.Certificate{}, err
	}
	ca, err := x509.ParseCertificate(pair.Certificate[0])
	if err != nil {
		return tls.Certificate{}, err
	}
	if now.Before(ca.NotBefore) || !now.Before(ca.NotAfter) {
		return tls.Certificate{}, fmt.Errorf("paired CA certificate is outside its validity period")
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return tls.Certificate{}, err
	}
	expires := now.AddDate(1, 0, 0)
	if expires.After(ca.NotAfter) {
		expires = ca.NotAfter
	}
	leaf := &x509.Certificate{
		Subject:     pkix.Name{CommonName: creds.TLSName},
		DNSNames:    []string{creds.TLSName},
		NotBefore:   now.Add(-5 * time.Minute),
		NotAfter:    expires,
		KeyUsage:    x509.KeyUsageDigitalSignature,
		ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	cert, err := makeCertificate(leaf, ca, &key.PublicKey, pair.PrivateKey)
	if err != nil {
		return tls.Certificate{}, err
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return tls.Certificate{}, err
	}
	return tls.X509KeyPair([]byte(cert), pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der}))
}

func makeCertificate(template, parent *x509.Certificate, public, signer any) (string, error) {
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return "", err
	}
	template.SerialNumber = serial.Add(serial, big.NewInt(1))
	der, err := x509.CreateCertificate(rand.Reader, template, parent, public, signer)
	if err != nil {
		return "", err
	}
	return string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})), nil
}
