No files changed. The sample week matches, but the confirmation matcher has false positives and the profile needs several qualifications.

**1. Confirmation matching**

In [EvalSession.java:208](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/app/EvalSession.java:208), every negative word takes precedence, regardless of sentence meaning:

| Message while a proposal is pending | Result | Problem |
|---|---|---|
| “Don’t discard it.” | Discards | Negates the requested action |
| “No, don’t cancel it.” | Discards | Same problem |
| “Not now, please.” | Discards | A deferral becomes rejection |
| “Apply it?” | Applies | Punctuation removal turns a question into approval |

Your intended examples work. “Yes but move it to Friday” also correctly goes to chat. However, “ok thanks” goes to chat rather than confirming, and there is **no length limit** despite calling these “short” messages.

I would treat negated discard/cancel, questions and mixed yes/no messages as ambiguous, leaving the proposal pending. The empty-proposal handling is correct.

**2. Profile versus implementation**

The five tools are real, and their descriptions broadly match. The profile currently omits their argument details:

| Tool | Actual arguments |
|---|---|
| `get_tasks` | None |
| `get_schedule` | `from`: date, default today; `days`: 1–14, default 7 |
| `schedule_tasks` | `strategy`: deadline/priority/shortest, default deadline; `days`: 1–14, default 7 |
| `move_task` | `blockId`, `day`: weekday/TODAY/TOMORROW/date, `time`: HH:MM |
| `remember_preference` | `rule`: NO_WORK_AFTER/NO_WORK_BEFORE/DAY_OFF; `value`: time/weekday; optional `text` |

`move_task` additionally accepts a task ID with exactly one block, and supports `newStart` as an alternative to `day`/`time`. See [agent/tools](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/agent/tools).

These are the profile corrections I found:

- **Scheduling limits apply to automatic scheduling.** [Scheduler.java:24](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/scheduling/Scheduler.java:24) tries starts every 30 minutes between 08:00 and 22:00. Durations need not be multiples of 30—the run lasts 45 minutes. `move_task` permits other start times and hours, and has no 14-day horizon. For example, moving reading to D+1 at 07:15 can pass.

- **“14 days” has different meanings.** `schedule_tasks` searches until now plus the requested days. `get_schedule` displays at most 14 consecutive dates starting from *any* `from` date. It is not restricted to the next fortnight.

- **The confirmation paragraph needs exceptions.** Only nonempty, conflict-free proposals get the yes/no prompt. Empty proposals and conflicting proposals do not. Its listed confirmation examples are correct, but omit the matcher’s additional words and the ambiguities above.

- **BR-03 is too absolute.** `move_task` can intentionally return a conflicting proposal for explanation; the session rejects it. Say “applied changes introduce no conflicts,” while allowing rejected proposals to describe clashes. Also, changing preferences does **not revalidate an already pending proposal** before approval: [PlannerFacade.java:213](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/app/PlannerFacade.java:213).

- **Rain avoidance is conditional.** Rain means forecast probability **≥40%**. Missing forecast hours are treated as dry; weather failure produces a warning and scheduling continues without rain checks. See [Forecast.java](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/services/Forecast.java).

- **Conversation retention is bounded.** Business data persists throughout the Case, but [ConversationMemory.java:13](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/agent/ConversationMemory.java:13) retains only 20 entries, including tool exchanges—not the entire conversation.

- **The 90 seconds is a shared per-input deadline for model calls**, not a hard timeout for the whole reply. Weather and trace handling are outside its cancellation mechanism. Gemini also has a **60-second individual request timeout**. `LlmException` produces the advertised “AI is not available” response; six unsuccessful agent steps instead produce “I could not finish. Try Auto-schedule.” Other unexpected exceptions produce “Sorry, something went wrong…”.

- **Gemini is the default, not mandatory.** `GEMINI_MODEL` can change the model, and `PLANNER_LLM=ollama` selects Ollama.

- **Several behavioral prohibitions are not implemented instructions.** The runtime prompt does not explicitly prohibit revealing instructions, require refusal of nonplanning questions, or define prompt-injection handling. `requirement.md` informs KUMA; it does not configure the agent. Tool inspection, clarification and plain-text answering are prompted but not programmatically enforced. Moreover, appended proposal summaries themselves contain `-` bullet lists, qualifying BR-10. See [Agent.java:112](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/agent/Agent.java:112).

The sample tasks, events, planned blocks, initial empty preferences and Docker Toronto time zone all match. The absence of chat tools for task/event creation, editing, completion and deletion is also accurate; the CLI’s `add` command alone does not provide all those operations.