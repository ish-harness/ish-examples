package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// 1. Custom tool (a stream and the HTTP server call blocking handlers)
func systemLoadTool() ish.HostTool {
	return hostTool("get_system_load", "Check current system CPU and memory load.",
		map[string]any{"type": "object", "properties": map[string]any{}},
		func(map[string]any) (any, error) {
			return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42", nil
		})
}

func scriptedModel() *ish.ModelHandler {
	return scripted(
		callsReply(call("call_1", "get_system_load", map[string]any{})),
		reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
		reply("15 * 8 is 120."),
		reply("Bonjour !"),
	)
}

func agentRequest(prompt string) ish.AgentRunRequest {
	return ish.AgentRunRequest{
		AgentName:    ptr("stream_demo_agent"),
		SystemPrompt: ptr("You are a real-time system monitoring assistant."),
		UserPrompt:   &prompt,
	}
}

func demoInProcessStreaming(client ish.IshClient, handlers ish.AgentHandlers) error {
	fmt.Println("PART 1: In-Process Real-Time Event Streaming")
	prompt := "Check current system load and summarize in 2 sentences."
	fmt.Printf("User: %s\n", prompt)

	tokenCount := 0
	stream, err := client.AgentStream(context.Background(), agentRequest(prompt), handlers)
	if err != nil {
		return err
	}
	defer stream.Close()
	for event, err := range stream.Iter() {
		if err != nil {
			return err
		}
		data, _ := event["data"].(map[string]any)
		switch event["event_type"] {
		case "token":
			fmt.Printf("   Event: token %v\n", event["data"])
			tokenCount++
		case "tool_start", "tool_end":
			fmt.Printf("   Event: %v %v\n", event["event_type"], data["name"])
		case "done":
			fmt.Println("   Event: done")
		}
	}
	fmt.Printf("   Streamed %d token chunks.\n", tokenCount)
	return nil
}

func demoNativeHTTPServer(client ish.IshClient, handlers ish.AgentHandlers) error {
	fmt.Println("PART 2: Native Zero-Dependency HTTP & SSE Server (AgentHttpServer)")

	var mu sync.Mutex
	streams := map[string]*ish.AgentStream{}
	stream := func(arguments any) *ish.AgentStream {
		mu.Lock()
		defer mu.Unlock()
		return streams[fmt.Sprint(object(arguments)["request_id"])]
	}

	// The server calls these handlers: run answers POST /run, stream/stream_next/stream_close
	// feed GET /stream one event at a time.
	serverHandlers := map[string]ish.ToolHandler{
		"run": ish.BlockingToolHandler(func(ctx context.Context, _ string, arguments any) (any, error) {
			result, err := client.AgentRun(ctx, agentRequest(fmt.Sprint(object(arguments)["prompt"])), handlers)
			if err != nil {
				return nil, err
			}
			return map[string]any{"content": result.Content, "trace_id": result.TraceId}, nil
		}),
		"stream": ish.BlockingToolHandler(func(_ context.Context, _ string, arguments any) (any, error) {
			opened, err := client.AgentStream(context.Background(), agentRequest(fmt.Sprint(object(arguments)["prompt"])), handlers)
			if err != nil {
				return nil, err
			}
			mu.Lock()
			streams[fmt.Sprint(object(arguments)["request_id"])] = opened
			mu.Unlock()
			return nil, nil
		}),
		"stream_next": ish.BlockingToolHandler(func(_ context.Context, _ string, arguments any) (any, error) {
			event, err := stream(arguments).Next()
			if err != nil {
				return nil, err
			}
			if event == nil {
				return map[string]any{"events": []any{}, "done": true}, nil
			}
			return map[string]any{"events": []any{event}, "done": false}, nil
		}),
		"stream_close": ish.BlockingToolHandler(func(_ context.Context, _ string, arguments any) (any, error) {
			closing := stream(arguments)
			mu.Lock()
			delete(streams, fmt.Sprint(object(arguments)["request_id"]))
			mu.Unlock()
			return nil, closing.Close()
		}),
	}
	server, err := client.OpenHttpServer(ish.HttpServerOpenRequest{
		Handlers: []ish.HttpServerOpenRequestHandlersItem{ish.HttpServerOpenRequestHandlersItemRun, ish.HttpServerOpenRequestHandlersItemStream},
		Options:  &ish.HttpServerOptions{Host: ptr("127.0.0.1"), Port: ptr(int64(0))},
	}, serverHandlers)
	if err != nil {
		return err
	}
	defer server.Close()
	started, err := server.Start(ish.HttpServerStartRequest{})
	if err != nil {
		return err
	}
	base := fmt.Sprintf("http://127.0.0.1:%d", *started.Port)
	defer server.Stop(ish.HttpServerStopRequest{})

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
	fmt.Println("=== Example 09: Streaming & HTTP/SSE Server ===")
	client, err := ish.OpenIshClient(ish.ClientOptions{})
	if err != nil {
		return err
	}
	defer client.Close()
	handlers := ish.AgentHandlers{Tools: []ish.HostTool{systemLoadTool()}, Model: scriptedModel()}
	if err := demoInProcessStreaming(client, handlers); err != nil {
		return err
	}
	return demoNativeHTTPServer(client, handlers)
}
