package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func run10InterceptorsAndGuardrails() error {
	fmt.Println("=== Example 10: Guardrails & Metrics ===")

	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	checker, err := ish.NewGuardrailChecker(client, ish.GuardrailCreateRequest{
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
	fmt.Printf("Safe check violation: %v\n", safeViolation)

	badViolation, err := checker.Check(ish.GuardrailCheckRequest{Payload: "rm -rf /data"})
	if err != nil {
		return err
	}
	if v := badViolation; v != nil {
		fmt.Printf("Blocked violation [%v]: %v\n", v.Type, v.Message)
	}

	metrics, err := ish.NewMetricsInterceptor(client)
	if err != nil {
		return err
	}
	defer metrics.Close()

	if err := metrics.RecordCall(ish.MetricsRecordCallRequest{EntityType: new("tool"), DurationMs: new(15.5)}); err != nil {
		return err
	}
	if err := metrics.RecordCall(ish.MetricsRecordCallRequest{EntityType: new("agent"), DurationMs: new(102.3)}); err != nil {
		return err
	}
	snap, err := metrics.Snapshot()
	if err != nil {
		return err
	}
	fmt.Printf("Metrics snapshot: calls=%v errors=%d total_duration_ms=%v\n", snap.Calls, snap.Errors, snap.TotalDurationMs)
	return nil
}
