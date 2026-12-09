package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run10InterceptorsAndGuardrails() error {
	fmt.Println("=== Example 10: Guardrails & Metrics ===")

	client, err := ish.Open("")
	if err != nil {
		return err
	}
	defer client.Close()

	checker, _, err := client.GuardrailCreateHandle(ish.GuardrailCreateRequest{
		DeniedCommands:  []string{"rm -rf", "drop database"},
		BlockedKeywords: []string{"API_SECRET_KEY"},
	})
	if err != nil {
		return err
	}
	defer checker.Close()

	safeViolation, err := checker.Check(ish.GuardrailCheckRequest{Payload: "SELECT * FROM Orders;"})
	if err != nil {
		return err
	}
	fmt.Printf("Safe check violation: %v\n", safeViolation.Violation)

	badViolation, err := checker.Check(ish.GuardrailCheckRequest{Payload: "rm -rf /data"})
	if err != nil {
		return err
	}
	if v := badViolation.Violation; v != nil {
		fmt.Printf("Blocked violation [%v]: %v\n", v.Type, v.Message)
	}

	metrics, _, err := client.MetricsCreateHandle(ish.MetricsCreateRequest{})
	if err != nil {
		return err
	}
	defer metrics.Close()

	if _, err := metrics.RecordCall(ish.MetricsRecordCallRequest{EntityType: new("tool"), DurationMs: new(15.5)}); err != nil {
		return err
	}
	if _, err := metrics.RecordCall(ish.MetricsRecordCallRequest{EntityType: new("agent"), DurationMs: new(102.3)}); err != nil {
		return err
	}
	snap, err := metrics.Snapshot(ish.MetricsSnapshotRequest{})
	if err != nil {
		return err
	}
	fmt.Printf("Metrics snapshot: calls=%v errors=%d total_duration_ms=%v\n", snap.Calls, snap.Errors, snap.TotalDurationMs)
	return nil
}
