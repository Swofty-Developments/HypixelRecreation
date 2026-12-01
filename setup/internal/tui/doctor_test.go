package tui

import "testing"

func TestDoctorIsAvailableBeforeAndAfterInstallation(t *testing.T) {
	for _, installed := range []bool{false, true} {
		found := false
		for _, entry := range homeItems(installed) {
			if entry.(item).Title() == "Diagnose startup" {
				found = true
			}
		}
		if !found {
			t.Fatalf("doctor missing from home menu, installed=%t", installed)
		}
	}
	found := false
	for _, entry := range dashboardItems() {
		if entry.(item).Title() == "Diagnose startup" {
			found = true
		}
	}
	if !found {
		t.Fatal("doctor missing from dashboard")
	}
}
