package main

import (
	"fmt"

	"github.com/ish-harness/ish-harness/sdks/go"
)

func run09StreamingAndServer() error {
	fmt.Println("=== Example 09: Streaming & Server Policy ===")

	client, err := ish.NewClient()
	if err != nil {
		return err
	}
	defer client.Close()

	policy := ish.NewHttpServerPolicy(client)
	if err := policy.ValidateBind("127.0.0.1", true); err != nil {
		return err
	}
	fmt.Println("Bind validation for 127.0.0.1 with auth token: allowed")

	if err := policy.ValidateBind("0.0.0.0", false); err != nil {
		fmt.Printf("Non-loopback bind without auth token rejected: %v\n", err)
	}
	return nil
}
