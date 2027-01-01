// Example 14: save session messages to PostgreSQL automatically. Set ISH_POSTGRES_URL to a postgres:// connection
// string. An Agent with a Persistence and a SessionID loads the session's messages before a run and saves the new ones
// after it; the application writes no save loop.
package main

import (
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/ish-harness/ish-harness/sdks/go/ish"
)

// askStored is one run with its own Persistence and Agent, as after a restart; it returns the stored roles.
func askStored(url, sessionID, prompt, answer string) []string {
	persistence := must(ish.NewPersistence(ish.PersistenceOptions{Path: url}))
	defer func() { check(persistence.Close()) }()
	// A scripted host model keeps the example free of model keys.
	agent := ish.Agent{Persistence: persistence, SessionID: &sessionID, ModelHandler: scripted(reply(answer))}
	must(agent.Run(prompt))
	var roles []string
	for _, message := range must(persistence.SessionMessages(sessionID)) {
		roles = append(roles, message.Role)
	}
	return roles
}

func run14PostgresSessions() {
	url := os.Getenv("ISH_POSTGRES_URL")
	if url == "" {
		fmt.Println("Skipped: set ISH_POSTGRES_URL to a postgres:// connection string to run this example.")
		return
	}
	sessionID := fmt.Sprintf("example-14-%d", time.Now().UnixNano()) // a new session for every invocation
	first := askStored(url, sessionID, "Remember that my name is Ada.", "Noted.")
	fmt.Println("Saved after the first run:", strings.Join(first, ", "))
	second := askStored(url, sessionID, "What is my name?", "Your name is Ada.")
	fmt.Println("Saved after the second run:", strings.Join(second, ", "))
}
