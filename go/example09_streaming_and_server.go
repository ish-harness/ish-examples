// Example 09: streaming and the native HTTP/SSE server. An agent streams events in process, and an HttpServer serves
// POST /run and GET /stream through plain-function tools that run and stream the same agent.
package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// streamDemoAgent is the agent both parts use: one custom tool and a scripted host model shared by every run.
func streamDemoAgent() ish.Agent {
	systemLoad := ish.Tool{Name: "get_system_load", Description: "Check current system CPU and memory load.",
		Function: func(map[string]any, *ish.Cancellation) (any, error) {
			return "CPU: 18.4%, Memory: 6.2GB / 32GB, Active Goroutines/Tasks: 42", nil
		}}
	return ish.Agent{
		Name:         new("stream_demo_agent"),
		Instructions: new("You are a real-time system monitoring assistant."),
		Tools:        []ish.Tool{systemLoad},
		ModelHandler: scripted(
			callsReply(call("call_1", "get_system_load", map[string]any{})),
			reply("CPU load is 18.4% and memory use is 6.2GB of 32GB."),
			reply("15 * 8 is 120."),
			reply("Bonjour !"),
		),
	}
}

func demoInProcessStreaming(agent ish.Agent) {
	fmt.Println("PART 1: In-Process Real-Time Event Streaming")
	prompt := "Check current system load and summarize in 2 sentences."
	fmt.Printf("User: %s\n", prompt)

	tokenCount := 0
	stream := must(agent.Stream(prompt))
	defer stream.Close()
	for event, err := range stream.Events() {
		if err != nil {
			panic(err)
		}
		data, _ := event.Data.(map[string]any)
		switch event.EventType {
		case "token":
			fmt.Printf("   Event: token %v\n", event.Data)
			tokenCount++
		case "tool_start", "tool_end":
			fmt.Printf("   Event: %v %v\n", event.EventType, data["name"])
		case "done":
			fmt.Println("   Event: done")
		}
	}
	must(stream.Result()) // reports an error that ended the stream
	fmt.Printf("   Streamed %d token chunks.\n", tokenCount)
}

func demoNativeHTTPServer(agent ish.Agent) {
	fmt.Println("PART 2: Native Zero-Dependency HTTP & SSE Server (HttpServer)")

	var mu sync.Mutex
	streams := map[string]*ish.AgentStream{}
	stream := func(args map[string]any) *ish.AgentStream {
		mu.Lock()
		defer mu.Unlock()
		return streams[fmt.Sprint(args["request_id"])]
	}

	// The server calls these tools: run answers POST /run, stream/stream_next/stream_close
	// feed GET /stream one event at a time.
	tools := []ish.Tool{
		{Name: "run", Description: "Run the agent for POST /run.", Parameters: "prompt: string",
			Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
				result, err := agent.Run(fmt.Sprint(args["prompt"]))
				if err != nil {
					return nil, err
				}
				return map[string]any{"content": result.Content, "trace_id": result.TraceID}, nil
			}},
		{Name: "stream", Description: "Open an agent stream for GET /stream.", Parameters: "request_id: string, prompt: string",
			Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
				opened, err := agent.Stream(fmt.Sprint(args["prompt"]))
				if err != nil {
					return nil, err
				}
				mu.Lock()
				streams[fmt.Sprint(args["request_id"])] = opened
				mu.Unlock()
				return nil, nil
			}},
		{Name: "stream_next", Description: "Read the next event of an open stream.", Parameters: "request_id: string",
			Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
				event, err := stream(args).Next()
				if err != nil {
					return nil, err
				}
				if event == nil {
					return map[string]any{"events": []any{}, "done": true}, nil
				}
				return map[string]any{"events": []any{event}, "done": false}, nil
			}},
		{Name: "stream_close", Description: "Close an open stream.", Parameters: "request_id: string",
			Function: func(args map[string]any, _ *ish.Cancellation) (any, error) {
				closing := stream(args)
				mu.Lock()
				delete(streams, fmt.Sprint(args["request_id"]))
				mu.Unlock()
				return nil, closing.Close()
			}},
	}
	server := must(ish.NewHttpServer(tools, ish.HttpServerOptionsInit{Host: "127.0.0.1", Port: new(0)}))
	defer server.Close()
	started := must(server.Start())
	base := fmt.Sprintf("http://127.0.0.1:%d", *started.Port)
	defer server.Stop()

	// 1. Health check
	health := must(http.Get(base + "/health"))
	var healthBody any
	err := json.NewDecoder(health.Body).Decode(&healthBody)
	health.Body.Close()
	check(err)
	fmt.Printf("1. GET /health -> Status %d: %s\n", health.StatusCode, canonical(healthBody))

	// 2. Synchronous run endpoint
	run := must(http.Post(base+"/run", "application/json", strings.NewReader(`{"prompt":"What is 15 * 8?"}`)))
	var runData map[string]any
	err = json.NewDecoder(run.Body).Decode(&runData)
	run.Body.Close()
	check(err)
	traceID, _ := runData["trace_id"].(string)
	fmt.Printf("2. POST /run -> Status %d\n", run.StatusCode)
	fmt.Printf("   Output: %v\n", runData["content"])
	fmt.Printf("   Trace recorded: %t\n", traceID != "")

	// 3. Server-Sent Events (SSE) streaming endpoint
	sse := must(http.Get(base + "/stream?prompt=Say+hello+in+French"))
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
			check(json.Unmarshal([]byte(data), &payload))
			tokenText = payload.Data
		}
	}
	fmt.Printf("   SSE events: %s\n", strings.Join(events, ", "))
	fmt.Printf("   SSE token data: %s\n", tokenText)
	check(scanner.Err())
}

func run09StreamingAndServer() {
	fmt.Println("=== Example 09: Streaming & HTTP/SSE Server ===")
	agent := streamDemoAgent()
	demoInProcessStreaming(agent)
	demoNativeHTTPServer(agent)
}
