package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

func demoInProcessStreaming(agent *ish.Agent) error {
	fmt.Println("PART 1: In-Process Real-Time Event Streaming")
	prompt := "Check current system load and summarize in 2 sentences."
	fmt.Printf("User: %s\n", prompt)

	tokenCount := 0
	stream := agent.Stream(context.Background(), prompt)
	for event := range stream.All() {
		switch event.EventType {
		case "token":
			fmt.Printf("   Event: token %v\n", event.Data)
			tokenCount++
		case "tool_start", "tool_end":
			fmt.Printf("   Event: %s %v\n", event.EventType, event.Data.(map[string]any)["name"])
		case "done":
			fmt.Println("   Event: done")
		}
	}
	if err := stream.Err(); err != nil {
		return err
	}
	fmt.Printf("   Streamed %d token chunks.\n", tokenCount)
	return nil
}

func demoNativeHTTPServer(client *ish.Client, agent *ish.Agent) error {
	fmt.Println("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)")

	server, err := ish.NewAgentHttpServer(client, ish.HTTPAgentAdapter{
		Run: func(ctx context.Context, prompt string) (any, error) {
			return agent.Run(ctx, prompt)
		},
		Stream: func(ctx context.Context, prompt string, emit ish.HTTPStreamWriter) error {
			stream := agent.Stream(ctx, prompt)
			for event := range stream.All() {
				if err := emit(event); err != nil {
					return err
				}
			}
			return stream.Err()
		},
	}, ish.HttpServerOptions{Host: ptr("127.0.0.1"), Port: ptr(int64(0))})
	if err != nil {
		return err
	}
	defer server.Close()
	started, err := server.Start()
	if err != nil {
		return err
	}
	base := fmt.Sprintf("http://127.0.0.1:%d", *started.Port)
	defer server.Stop()

	// 1. Health check
	health, err := http.Get(base + "/health")
	if err != nil {
		return err
	}
	var healthBody any
	err = json.NewDecoder(health.Body).Decode(&healthBody)
	health.Body.Close()
	if err != nil {
		return err
	}
	fmt.Printf("1. GET /health -> Status %d: %s\n", health.StatusCode, canonical(healthBody))

	// 2. Synchronous run endpoint
	run, err := http.Post(base+"/run", "application/json", strings.NewReader(`{"prompt":"What is 15 * 8?"}`))
	if err != nil {
		return err
	}
	var runData map[string]any
	err = json.NewDecoder(run.Body).Decode(&runData)
	run.Body.Close()
	if err != nil {
		return err
	}
	traceID, _ := runData["trace_id"].(string)
	fmt.Printf("2. POST /run -> Status %d\n", run.StatusCode)
	fmt.Printf("   Output: %v\n", runData["content"])
	fmt.Printf("   Trace recorded: %t\n", traceID != "")

	// 3. Server-Sent Events (SSE) streaming endpoint
	sse, err := http.Get(base + "/stream?prompt=Say+hello+in+French")
	if err != nil {
		return err
	}
	defer sse.Body.Close()
	contentType, _, _ := strings.Cut(sse.Header.Get("Content-Type"), ";")
	fmt.Printf("3. GET /stream (Server-Sent Events) -> Status %d (%s)\n", sse.StatusCode, contentType)
	var events []string
	tokenText := ""
	scanner := bufio.NewScanner(sse.Body)
	scanner.Buffer(make([]byte, 1<<20), 1<<20)
	for scanner.Scan() {
		line := scanner.Text()
		if name, ok := strings.CutPrefix(line, "event:"); ok {
			events = append(events, strings.TrimSpace(name))
		} else if data, ok := strings.CutPrefix(line, "data:"); ok && len(events) > 0 && events[len(events)-1] == "token" {
			var payload struct {
				Data string `json:"data"`
			}
			if err := json.Unmarshal([]byte(data), &payload); err != nil {
				return err
			}
			tokenText = payload.Data
		}
	}
	fmt.Printf("   SSE events: %s\n", strings.Join(events, ", "))
	fmt.Printf("   SSE token data: %s\n", tokenText)
	return scanner.Err()
}

func run09StreamingAndServer() error {
	client, err := ish.NewClient("")
	if err != nil {
		return err
	}
	defer client.Close()

	// 1. Custom tool
	getSystemLoad := tool("get_system_load", "Check current system CPU and memory load.",
		map[string]any{"type": "object", "properties": map[string]any{}},
		func(map[string]any) (any, error) {
			return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42", nil
		})
	agent := ish.NewAgent(client, ish.AgentRequest{
		AgentName: ptr("stream_demo_agent"),
		ModelProvider: scripted(
			callsReply(call("call_1", "get_system_load", map[string]any{})),
			reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
			reply("15 * 8 is 120."),
			reply("Bonjour !"),
		),
		Instructions: ptr("You are a real-time system monitoring assistant."),
		Tools:        []ish.Tool{getSystemLoad},
	})

	fmt.Println("=== Example 09: Streaming & HTTP/SSE Server ===")
	if err := demoInProcessStreaming(agent); err != nil {
		return err
	}
	return demoNativeHTTPServer(client, agent)
}
