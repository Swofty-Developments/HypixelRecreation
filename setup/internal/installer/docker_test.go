package installer

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func fakeDocker(t *testing.T, script string) string {
	t.Helper()
	dir := t.TempDir()
	path := filepath.Join(dir, "docker")
	if err := os.WriteFile(path, []byte("#!/bin/sh\nset -eu\n"+script), 0o755); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PATH", dir+string(os.PathListSeparator)+os.Getenv("PATH"))
	return dir
}

func TestExitHintsPreserveDatabaseAndDistinguishSIGKILL(t *testing.T) {
	if hints := strings.Join(exitHints("hypixel_mongo", 62, false), " "); strings.Contains(hints, "volume rm") || !strings.Contains(hints, "back up") {
		t.Fatal(hints)
	}
	if hints := strings.Join(exitHints("proxy", 137, false), " "); !strings.Contains(hints, "does not establish") {
		t.Fatal(hints)
	}
}
