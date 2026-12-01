package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run10InterceptorsAndGuardrails() error {
	fmt.Println("=== Example 10: Guardrails & Metrics ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	checker, err := ish.NewGuardrailChecker(
		client,
		[]string{"rm -rf", "drop database"},
		[]string{"API_SECRET_KEY"},
	)
	if err != nil {
		return err
	}
	defer checker.Close()

	safeViolation, err := checker.Check("SELECT * FROM Orders;")
	if err != nil {
		return err
	}
	fmt.Printf("Safe check violation: %v\n", safeViolation)

	badViolation, err := checker.Check("rm -rf /data")
	if err != nil {
		return err
	}
	if badViolation != nil {
		fmt.Printf("Blocked violation [%v]: %v\n", badViolation["type"], badViolation["message"])
	}

	metrics, err := ish.NewMetrics(client)
	if err != nil {
		return err
	}
	defer metrics.Close()

	if err := metrics.RecordCall("tool", ish.Float64Ptr(15.5)); err != nil {
		return err
	}
	if err := metrics.RecordCall("agent", ish.Float64Ptr(102.3)); err != nil {
		return err
	}
	snap, err := metrics.Snapshot()
	if err != nil {
		return err
	}
	fmt.Printf("Metrics snapshot: %v\n", snap)
	return nil
}
