package main

import (
	"bytes"
	"context"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestCLI(t *testing.T) {
	buildDir := t.TempDir()
	binary := filepath.Join(buildDir, "setrelay")
	if output, err := exec.Command("go", "build", "-o", binary, ".").CombinedOutput(); err != nil {
		t.Fatalf("build CLI: %v\n%s", err, output)
	}
	dataDir := t.TempDir()
	plan, err := os.ReadFile("../../internal/relay/testdata/plan.yaml")
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dataDir, "plan.yaml"), plan, 0600); err != nil {
		t.Fatal(err)
	}

	for _, tc := range []struct {
		name   string
		args   []string
		status int
		stdout string
		stderr string
	}{
		{name: "help", args: []string{"--help"}, stdout: "Usage:"},
		{name: "serve help", args: []string{"serve", "--help"}, stderr: "-pair-address"},
		{name: "version", args: []string{"version"}, stdout: "setrelay "},
		{name: "version with arguments", args: []string{"version", "extra"}, status: 1, stderr: "version takes no arguments"},
		{name: "no command", status: 1, stderr: "a command is required"},
		{name: "unknown command", args: []string{"unknown"}, status: 1, stderr: `unknown command "unknown"`},
		{name: "old pairing command", args: []string{"pair"}, status: 1, stderr: "setrelay serve --pair"},
		{name: "missing data dir", args: []string{"validate"}, status: 1, stderr: "specify --data-dir"},
		{name: "unexpected positional argument", args: []string{"validate", "--data-dir", dataDir, "extra"}, status: 1, stderr: "no positional arguments"},
		{name: "unknown flag", args: []string{"validate", "--unknown"}, status: 1, stderr: "flag provided but not defined"},
		{name: "validate", args: []string{"validate", "--data-dir", dataDir}, stdout: "Validated plan"},
		{name: "pair address alone", args: []string{"serve", "--data-dir", dataDir, "--pair-address", "localhost:8443"}, status: 1, stderr: "--pair-address requires --pair"},
		{name: "invalid pair address", args: []string{"serve", "--data-dir", dataDir, "--listen", "127.0.0.1:0", "--pair", "--pair-address", "localhost:65536"}, status: 1, stderr: "--pair-address requires a phone-reachable HOST:PORT"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			var stdout, stderr bytes.Buffer
			cmd := exec.CommandContext(ctx, binary, tc.args...)
			cmd.Stdout = &stdout
			cmd.Stderr = &stderr
			status := 0
			if err := cmd.Run(); err != nil {
				var exit *exec.ExitError
				if ctx.Err() != nil || !errors.As(err, &exit) {
					t.Fatalf("run CLI: %v\n%s", err, stderr.String())
				}
				status = exit.ExitCode()
			}
			if status != tc.status {
				t.Errorf("exit status = %d, want %d", status, tc.status)
			}
			for _, stream := range []struct{ name, got, want string }{
				{"stdout", stdout.String(), tc.stdout},
				{"stderr", stderr.String(), tc.stderr},
			} {
				if stream.want == "" && stream.got != "" || !strings.Contains(stream.got, stream.want) {
					t.Errorf("%s = %q, want %q", stream.name, stream.got, stream.want)
				}
			}
		})
	}
}
