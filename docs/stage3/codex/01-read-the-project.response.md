No files changed. Below, `src/…` means `PlannedAgent/src/main/java/ca/yorku/plannedagent/`; `KUMA/…` means `KUMA-Java/course-demo/…`.

1. **Real agent entry point**

   `PlannerFacade.chat(message)` in [PlannerFacade.java](C:/Users/<me>/IdeaProjects/PlannedAgent/src/main/java/ca/yorku/plannedagent/app/PlannerFacade.java) calls `Agent.handle(message, workspace)` in `src/agent/Agent.java`. That runs the model/tool loop and returns `AgentReply`: **`text` is the answer; `proposal` holds proposed schedule changes**. GUI chat and CLI `ask` both use this facade.

2. **Session state**

   - `Agent` owns `ConversationMemory`: the last **20 entries**, including tool exchanges; memory only.
   - `PlannerFacade` owns `pending`: the unconfirmed proposal; memory only.
   - `Workspace` owns tasks, fixed events, schedule, preferences and ID counter. `JsonStorage` persists these in `workspace.json`; undo/redo uses `history.json`.

   Recreating the facade/agent every input loses conversation and pending confirmation. Reloading storage restores saved business data; creating a fresh `Workspace` loses that too. Keep the **same facade, agent and workspace for the whole Case**.

3. **Model configuration and Docker**

   `src/app/App.java`, `Config.java` and `.env.example` define:

   | Provider | Configuration | Connect/request timeout |
   |---|---|---|
   | Gemini, default | `GEMINI_API_KEY`, `GEMINI_MODEL=gemini-3.5-flash-lite` | 10s / 60s |
   | Ollama | `PLANNER_LLM=ollama`, `OLLAMA_URL=http://localhost:11434`, `OLLAMA_MODEL=qwen3.5` | 5s / 180s |

   Nonblank environment variables override working-directory `.env`; `--llm` overrides provider selection. Timeouts are hardcoded in `src/ai/GeminiClient.java` and `OllamaClient.java`.

   KUMA starts Java in `/workspace`; your host `.env` is not copied by its Dockerfile. Pass provider variables with Docker `-e`. `OPENAI_API_KEY` does nothing for this agent. Ollama’s `localhost` would mean the container; configure a reachable server address.

4. **Build and current main behavior**

   From PlannedAgent, run **`.\mvnw.cmd package`** with JDK 21. [pom.xml](C:/Users/<me>/IdeaProjects/PlannedAgent/pom.xml) builds `target/plannedagent.jar`, including dependencies, with main class `ca.yorku.plannedagent.app.App`.

   No arguments: opens Swing, or prints CLI help when headless. Arguments: executes one CLI command and exits. Currently `--eval-session` prints “Unknown command” and help; it does not read the JSON protocol.

5. **Required changes and risks**

   Follow [EvalMain.java](C:/Users/<me>/IdeaProjects/KUMA-Java/course-demo/java-example/src/main/java/EvalMain.java) and [java_session.py](C:/Users/<me>/IdeaProjects/KUMA-Java/course-demo/java_session.py):

   - Add an `--eval-session` branch: initialize once, read UTF-8 JSON lines until EOF, call the facade, and flush `{"id":"…","output":"actual answer","telemetry_export_ok":false}` per input. Match IDs; exit nonzero on execution failures; close resources on EOF.
   - Reserve **stdout for JSON**. CLI help, progress and confirmation prompts would corrupt it; diagnostics belong on stderr.
   - Handle **apply/discard as subsequent inputs** calling facade methods. Chat has no apply/discard tool; CLI confirmation reads stdin and could block or consume protocol messages. Preserve proposal review and conflict checks.
   - Enforce a **whole-input deadline below 120 seconds**. Six model calls plus weather requests can exceed it; Ollama’s single-request timeout already exceeds it.
   - Change [KUMA/Dockerfile](C:/Users/<me>/IdeaProjects/KUMA-Java/course-demo/Dockerfile) from Java 17 to **21**, copy the built jar as `my-agent.jar`, then rebuild.
   - Set an explicit Toronto time zone: `Clock.systemDefaultZone()` otherwise follows the container. Stored times have no zone.
   - Choose initial data deliberately. Default storage is `${user.home}/.plannedagent/workspace.json`—normally `/root/.plannedagent/workspace.json` here, **outside `/results`** and lost with container removal. `PLANNER_DATA` changes it; mounted persistence needs Case isolation.
   - Rewrite [requirement.md](C:/Users/<me>/IdeaProjects/KUMA-Java/course-demo/requirement.md) with actual capabilities, confirmation behavior and starting data. Chat currently cannot create tasks; extraction/save is a separate facade path.
   - The example’s OpenAI telemetry wrapper cannot wrap these custom HTTP clients. Missing capture may remain `false`; only report success after verified export. Use project-specific preflight inputs; the calculator mock does not support PlannedAgent.