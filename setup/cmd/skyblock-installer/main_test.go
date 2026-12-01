package main

import (
	"bytes"
	"context"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func offlineDocker(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	log := filepath.Join(dir, "commands")
	t.Setenv("CLI_DOCKER_COMMANDS", log)
	t.Setenv("PATH", dir+string(os.PathListSeparator)+os.Getenv("PATH"))
	if err := os.WriteFile(filepath.Join(dir, "docker"), []byte("#!/bin/sh\nprintf '%s\\n' \"$*\" >> \"$CLI_DOCKER_COMMANDS\"\necho 'Docker daemon unavailable' >&2\nexit 1\n"), 0o755); err != nil {
		t.Fatal(err)
	}
	return log
}

func TestDoctorTakesPrecedenceOverInstallAndHeadlessFlags(t *testing.T) {
	log := offlineDocker(t)
	t.Setenv(headlessEnv, "1")
	dir := filepath.Join(t.TempDir(), "not-installed")
	var out, stderr bytes.Buffer
	code := runCLI(context.Background(), []string{"--doctor", "--headless", "--reinstall", "--dir", dir}, &out, &stderr)
	if code != 1 || !strings.Contains(out.String(), "diagnostic report") {
		t.Fatalf("code=%d output=%s error=%s", code, out.String(), stderr.String())
	}
	if _, err := os.Stat(dir); !os.IsNotExist(err) {
		t.Fatal("doctor created installation directory")
	}
	commands, _ := os.ReadFile(log)
	for _, forbidden := range []string{" up ", " pull ", " start ", " build ", " down ", "rm ", "update "} {
		if strings.Contains(" "+strings.ReplaceAll(string(commands), "\n", "\n "), forbidden) {
			t.Fatal(string(commands))
		}
	}
}

func TestDoctorReportIsPrivateAndNeverOverwritesExistingFiles(t *testing.T) {
	offlineDocker(t)
	dir := t.TempDir()
	report := filepath.Join(dir, "support.txt")
	var stdout, stderr bytes.Buffer
	code := runCLI(context.Background(), []string{"--doctor", "--dir", dir, "--report", report}, &stdout, &stderr)
	if code != 1 {
		t.Fatalf("offline daemon should produce findings, got %d", code)
	}
	data, err := os.ReadFile(report)
	if err != nil || !bytes.Contains(data, []byte("diagnostic report")) {
		t.Fatalf("%s %v", data, err)
	}
	info, _ := os.Stat(report)
	if info.Mode().Perm() != 0o600 {
		t.Fatalf("report mode=%v", info.Mode().Perm())
	}
	if stdout.Len() != 0 {
		t.Fatal("report mode duplicated report to stdout")
	}
	before := string(data)
	stdout.Reset()
	stderr.Reset()
	if got := runCLI(context.Background(), []string{"--doctor", "--report", report}, &stdout, &stderr); got != 1 || !strings.Contains(stderr.String(), "not overwritten") {
		t.Fatalf("%d %s", got, stderr.String())
	}
	data, _ = os.ReadFile(report)
	if string(data) != before {
		t.Fatal("existing report was overwritten")
	}
}

func TestReportFlagCannotAccidentallyStartInstallation(t *testing.T) {
	log := offlineDocker(t)
	var out, stderr bytes.Buffer
	report := filepath.Join(t.TempDir(), "report.txt")
	if got := runCLI(context.Background(), []string{"--report", report}, &out, &stderr); got != 2 {
		t.Fatal(got)
	}
	if _, err := os.Stat(log); !os.IsNotExist(err) {
		t.Fatal("Docker was invoked")
	}
	if _, err := os.Stat(report); !os.IsNotExist(err) {
		t.Fatal("unexpected report file")
	}
}

func TestReportRejectsSymlinkWithoutChangingTarget(t *testing.T) {
	dir := t.TempDir()
	target := filepath.Join(dir, "target")
	report := filepath.Join(dir, "report")
	os.WriteFile(target, []byte("keep"), 0o600)
	if err := os.Symlink(target, report); err != nil {
		t.Skip(err)
	}
	var out, stderr bytes.Buffer
	if got := runCLI(context.Background(), []string{"--doctor", "--report", report}, &out, &stderr); got != 1 {
		t.Fatal(got)
	}
	data, _ := os.ReadFile(target)
	if string(data) != "keep" {
		t.Fatal("report followed a symlink")
	}
}
