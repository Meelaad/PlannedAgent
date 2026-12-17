# PlannedAgent: an AI planning agent

EECS 3311 Software Design, Fall 2026. Course project by Milad Jafarieh.

PlannedAgent turns a quick list of things to do into a week plan with no clashes.

* You describe several tasks in one sentence and the agent splits them into separate tasks.
* It plans your week around your classes, your rules ("no studying after 10pm") and the weather.
* It shows you a proposal that you can apply, change by chat, or undo.

It has a Swing GUI and a command-line interface. It runs on the free Gemini API, or on a local Qwen model through Ollama.

## Project stages

| Stage | Deliverable | Status |
|---|---|---|
| 1: Design | [Stage 1 Design Report](docs/stage1/Stage1-Design-Report.md) (overview, 11 features, class / use-case / sequence diagrams, 7 design patterns, traceability) | Done |
| 2: Implementation | Source code in `src/`, this setup guide, [Stage 2 Implementation Report](docs/stage2/stage2-report.pdf) (feature mapping, patterns, updated class and sequence diagrams, changes, AI collaboration, verification) | Done |
| 3: Testing | 234 JUnit tests, KUMA agent profile and ten official Cases, failure analysis, fixes and retest, [Stage 3 Testing and Validation Report](docs/stage3/stage3-report.pdf) | Done |

## Features

| ID | Feature | GUI | CLI |
|---|---|---|---|
| F01 | Add tasks from plain text (AI) | Tasks panel, Add from text | `add "<text>"` |
| F02 | Manage tasks and their status | New, Edit, Mark done, Delete | `new`, `tasks`, `done <id>`, `delete <id>` |
| F03 | Fixed events and calendar export | Add event, Export .ics | `event add ...`, `events`, `export <file>` |
| F04 | Auto-schedule with a strategy | Strategy + Auto-schedule | `schedule --strategy deadline` |
| F05 | Plan the week with the agent (AI) | Chat panel | `ask "plan my week"` |
| F06 | Check conflicts | Check conflicts | `conflicts` |
| F07 | Change the plan by chat, undo and redo | Chat panel, Undo, Redo | `ask "..."`, `undo`, `redo` |
| F08 | Weather-aware scheduling | Outdoor box on a task | rain warnings in `schedule` / `conflicts` |
| F09 | Remember preferences (AI) | Chat: "I never study after 10pm" | `ask "I never study after 10pm"` |
| F10 | End-of-day review (AI, with fallback) | Review today | `review` |
| F11 | Weekly report (AI, with fallback) | Weekly report | `report` |

The AI never changes your plan directly. Every change is shown as a proposal first; nothing happens until you apply it, and an applied change can be undone.

## Demo videos

* GUI: https://youtu.be/BwwiOlb1ZvE (all 11 features in the window)
* CLI: https://youtu.be/JmfYR--l6z8 (the same features from the terminal)

The [Stage 2 report](docs/stage2/stage2-report.pdf) links every feature to its start time in both videos and has screenshots of each one.

## Prerequisites

* **Java 21** (a JDK, for example Eclipse Temurin 21). Check with `java -version`.
* **An LLM**, one of:
  * **Gemini (default):** a free API key from [Google AI Studio](https://aistudio.google.com/apikey).
  * **Ollama (local, no key):** install [Ollama](https://ollama.com), then run `ollama pull qwen3.5`.
* Internet access for Gemini and for the weather forecast ([Open-Meteo](https://open-meteo.com), free, no key).

Maven does not need to be installed: the project includes the Maven wrapper (`mvnw` / `mvnw.cmd`), which downloads the right Maven version the first time. Dependencies (Gson, OkHttp, OpenTelemetry, JUnit 5) are downloaded by Maven automatically.

## Setup

1. Clone the repository and open a terminal in its folder.
2. Create your local settings file from the example:

   ```sh
   cp .env.example .env        # Windows: copy .env.example .env
   ```

3. Open `.env` and either paste your Gemini key into `GEMINI_API_KEY`, or set `PLANNER_LLM=ollama` to use the local model.

`.env` is listed in `.gitignore` and must never be committed. Only `.env.example`, which has placeholders, is in the repository. Settings can also be given as environment variables, which win over the file.

| Setting | Default | Meaning |
|---|---|---|
| `PLANNER_LLM` | `gemini` | `gemini` or `ollama` |
| `GEMINI_API_KEY` | none | your key (kept only in `.env`) |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | Gemini model name |
| `OLLAMA_URL` | `http://localhost:11434` | where Ollama runs |
| `OLLAMA_MODEL` | `qwen3.5` | local model name |
| `PLANNER_LAT`, `PLANNER_LON` | York University | location for the rain forecast |
| `PLANNER_DATA` | `~/.plannedagent` | where your data and the activity log are saved |

Without a working LLM the app still starts: the non-AI features keep working, and the AI features tell you what to fix.

## Build and run

```sh
./mvnw package              # Windows: mvnw.cmd package   (builds target/plannedagent.jar and runs the tests)
```

**GUI:** run with no arguments.

```sh
./plannedagent              # Windows: plannedagent.cmd
java -jar target/plannedagent.jar
```

**CLI:** give a command. Run it from the project folder so it finds `.env`.

```sh
./plannedagent help
./plannedagent add "EECS 3311 report Friday about 3 hours, gym twice, groceries"
./plannedagent event add "EECS 3311 lecture" 2026-11-11T10:00 2026-11-11T11:30
./plannedagent ask "I never study after 9pm"
./plannedagent ask "plan my week"
./plannedagent week
./plannedagent ask "move gym to Wednesday at 7am"
./plannedagent undo
./plannedagent review
./plannedagent report
./plannedagent export week.ics
```

Commands that make a proposal (`schedule`, `ask`, `review`) show it and ask before applying; add `--yes` to apply without asking (useful for scripts). Each `ask` starts a new conversation; the GUI chat keeps the conversation going.

You can also open the folder in IntelliJ IDEA or Eclipse as a Maven project and run `ca.yorku.plannedagent.app.App`.

### CLI options

| Option | What it does |
|---|---|
| `--input <file>` | Reads the text for `add` or `ask` from a file instead of the command line. With no command, `--input` runs the agent (`ask`) on the file. |
| `--input -` | Reads the text from standard input (a pipe). Add `--yes` too, because standard input can't answer the y/N question after that. |
| `--llm gemini` or `--llm ollama` | The LLM for this run, instead of `PLANNER_LLM`. It also works for the GUI: `./plannedagent --llm ollama`. |
| `--yes` | Applies the proposal (or saves the tasks) without asking. |
| `--strategy deadline\|priority\|shortest` | The order `schedule` uses (default `deadline`). |

The text can be up to 10,000 characters, and files saved from Windows PowerShell with `>` work too. `./plannedagent help` lists every command and option.

### Example: run the agent on a task file

The `examples/` folder has two input files: `new-tasks.txt` (three things to do, one per line) and `task.txt` (what the agent should do: "Plan my week. I never study after 9pm.").

```
$ java -jar target/plannedagent.jar add --input examples/new-tasks.txt --yes
1. Essay draft | 120 min | due Fri Nov 27 23:59 | HIGH
2. Gym (1/2) | 60 min | due none | MEDIUM
3. Gym (2/2) | 60 min | due none | MEDIUM
4. Call mom | 15 min | due Sun Nov 22 20:00 | MEDIUM
Saved.

$ java -jar target/plannedagent.jar --llm gemini --input examples/task.txt
  ... using remember_preference
  ... using schedule_tasks
I have created a proposal to schedule your tasks starting tomorrow morning, keeping all study times before 9 PM. You can now apply these changes.

Schedule (deadline first): 4 new blocks.
- Add 'Call mom' Sat Nov 21 08:00-08:15
- Add 'Essay draft' Sat Nov 21 08:30-10:30
- Add 'Gym (1/2)' Sat Nov 21 10:30-11:30
- Add 'Gym (2/2)' Sat Nov 21 11:30-12:30
Apply this? [y/N] y
Applied 4 changes.
```

This run was on Fri Nov 20, 2026. The dates follow the day you run it, and the AI's wording changes a little each time. From a pipe instead of a file:

```sh
echo "move Gym (2/2) to Sunday at 10am" | java -jar target/plannedagent.jar ask --input - --yes
Get-Content examples\task.txt | java -jar target\plannedagent.jar --input - --yes    # Windows PowerShell
```

These commands use your normal data folder. To try them on an empty one, set `PLANNER_DATA` first (see Sample data below).

## Sample data

`sample-data/workspace.json` is a small example to try the app without typing everything in: six tasks, lectures and work shifts for Nov 11 to 21, 2026, and one rule (no work after 21:00). It has no personal data and no keys.

Copy it to a local data folder (`.plannedagent/` is git-ignored) and point the app at the copy:

```sh
cp -r sample-data .plannedagent
PLANNER_DATA=.plannedagent ./plannedagent tasks
PLANNER_DATA=.plannedagent ./plannedagent schedule
```

On Windows, or to keep using it, put `PLANNER_DATA=.plannedagent` in `.env` instead.

## Example

```
$ ./plannedagent ask "plan my week"
  ... using get_tasks
  ... using get_schedule
  ... using schedule_tasks
Here is a plan for your week. It keeps your rule of no work after 21:00:
- Mon Nov 9 20:00-21:00: Gym (1/2)
- Tue Nov 10 08:00-11:00: EECS 3311 report
- Tue Nov 10 11:00-12:00: Gym (2/2)
- Tue Nov 10 12:00-12:30: Groceries
Would you like to apply it?

Schedule (deadline first): 4 new blocks.
- Add 'EECS 3311 report' Tue Nov 10 08:00-11:00
- Add 'Gym (1/2)' Mon Nov 9 20:00-21:00
- Add 'Gym (2/2)' Tue Nov 10 11:00-12:00
- Add 'Groceries' Tue Nov 10 12:00-12:30
Apply this? [y/N] y
Applied 4 changes.
```

## Stage 3: KUMA evaluation

`java -jar target/plannedagent.jar --eval-session` runs the agent for KUMA. It reads one JSON line per input on stdin and answers with one JSON line on stdout (`{"id", "output", "telemetry_export_ok"}`). One process is one KUMA Case, so the conversation, the plan and a waiting proposal carry over between inputs. Every session starts from the same sample week (5 tasks, 4 fixed events, 2 planned blocks, dates relative to today) in a temp folder, so your own `~/.plannedagent` data is never touched. When a reply has a proposal it ends with "Reply yes to apply it, or no to discard it.", and the next input can say yes or no. Each input gets at most 90 seconds of model time, and every LLM call and tool call is sent as a trace span to KUMA. The code is in `app/EvalSession.java`, `EvalSampleWeek.java`, `EvalInstrumentation.java` and `EvalTrace.java`.

The `kuma/` folder is the course-demo from the KUMA template, with `requirement.md` (the agent profile KUMA uses to make the cases) and a Dockerfile for Java 21 in the Toronto time zone. You need Docker Desktop running.

Build the jar and the image (PowerShell, from the repo folder):

```powershell
.\mvnw.cmd package
Copy-Item target\plannedagent.jar kuma\my-agent.jar
cd kuma
New-Item -ItemType Directory -Path results -Force | Out-Null
docker build -t java-agent-eval:course .
```

The next two commands run in the `kuma` folder.

Local check with your own questions (free for KUMA, but it calls Gemini):

```powershell
$env:PLANNER_LLM = 'gemini'
$env:PREFLIGHT_INPUTS = '["What do I have due in the next few days?", "I never want to work after 9pm. Can you plan my week?", "Yes, please apply it."]'
docker run --rm -e GEMINI_API_KEY -e PLANNER_LLM -e PREFLIGHT_INPUTS --mount "type=bind,source=$($PWD.Path)/results,target=/results" java-agent-eval:course python preflight.py
```

It should end with `Preflight: execution PASS; 3 Inputs in one Java session`. `GEMINI_API_KEY` has to be set in your terminal (Docker only gets the name with `-e`, the key itself is never in a file).

Official evaluation (uses KUMA credit, one Case per run):

```powershell
$kumaSecure = Read-Host 'KUMA API key' -AsSecureString
$env:KUMA_API_KEY = [System.Net.NetworkCredential]::new('', $kumaSecure).Password
$env:KUMA_MAX_STEPS = '3'
docker run --rm -e KUMA_API_KEY -e GEMINI_API_KEY -e PLANNER_LLM -e KUMA_MAX_STEPS --mount "type=bind,source=$($PWD.Path)/results,target=/results" java-agent-eval:course
Remove-Item Env:KUMA_API_KEY
```

A finished run prints `Run state: report_ready`. The generated Case is `results/run_<id>-case.json`, the Judge report is `results/run_<id>.json`, and the step submissions with the trace evidence are under `results/.kuma/runs/run_<id>/`. The ten official Cases, the logs and the Codex prompts are in `docs/stage3/`.

`kuma\run-kuma.ps1` runs the same commands and saves the console output to `docs/stage3/logs/`. It finds its own folder, so the examples below are run from the repository folder (`cd ..` if you are still in `kuma`). It reads `GEMINI_API_KEY` and `KUMA_API_KEY` from your Windows user variables and only passes their names to Docker.

```powershell
cd ..
.\kuma\run-kuma.ps1 -Mode preflight -Log my-check.log -Inputs '["Plan my week please", "yes"]'
.\kuma\run-kuma.ps1 -Mode evaluate -Log case-01.log
.\kuma\run-kuma.ps1 -Mode rerun -Log case-03.log -CaseFile run_<id>-case.json
.\kuma\run-kuma.ps1 -Mode strategies -Log strategies.log
```

`-Mode rerun` runs a saved Case again with `kuma/rerun_saved_case.py`, without generating a new one, so only the Judge credit is used. The Case file has to be in `kuma/results/`. On a fresh clone that folder is empty, so copy one of the saved Cases first, for example `Copy-Item docs\stage3\evidence\official\case-01-run_48fd485b4439488797fc5188707bc135\run_48fd485b4439488797fc5188707bc135-case.json kuma\results\` and then `-CaseFile run_48fd485b4439488797fc5188707bc135-case.json`. I used it when the Judge call failed with "Service is busy", and with `-Image java-agent-eval:fixed` to retest the fixed agent on the same Cases. That image was built from the retested commit `8ebe3e6` (section 1.3 of the report), with the build block above and `docker build -t java-agent-eval:fixed .` as the last line. Commit `5089a7e` adds a few small changes after the retests (section 5.1), and I built it the same way as `java-agent-eval:final`. The commits after it only make small fixes to the yes/no filter and one note, and update the report. The official runs used `java-agent-eval:course` built from the evaluated commit `cd45e78`.

## Tests

```sh
./mvnw test
```

The JUnit 5 tests cover the model and task states, the scheduler and strategies, conflicts, commands with undo and redo, storage, the LLM and weather adapters (against a local stub server), the agent loop and its tools (with a scripted fake LLM), the facade, the CLI and the KUMA eval session (protocol, state between inputs, yes/no, the time budget and trace export). No test needs an API key or the internet. There are 234 tests.

## How it is built

```
src/main/java/ca/yorku/plannedagent/
  model/        Task and its states, Workspace, Plan, TimeBlock, FixedEvent, Preference, Conflict
  scheduling/   Scheduler, the three strategies, ConflictChecker
  commands/     PlanCommand, AddBlockCommand, MoveBlockCommand, CommandHistory, Proposal
  agent/        Agent loop, ConversationMemory, Tool and the five tools (agent/tools)
  ai/           LlmClient, GeminiClient, OllamaClient, TaskExtractor
  services/     weather (Open-Meteo), weekly report, .ics export, JSON storage
  app/          App (start-up), PlannerFacade, EventBus, ActivityLog, Config, and the KUMA eval session (Eval*)
  ui/           MainWindow, MainController, dialogs (Swing) and PlannerCli
```

| Pattern | Where |
|---|---|
| Strategy | `Scheduler` with `DeadlineFirstStrategy`, `PriorityFirstStrategy`, `ShortestFirstStrategy` |
| State | `Task` with `TodoState`, `ScheduledState`, `MissedState`, `DoneState` |
| Command | `PlanCommand`, `AddBlockCommand`, `MoveBlockCommand`, `CommandHistory` (undo / redo) |
| Observer | `EventBus`, `PlannerObserver`, `MainController`, `ActivityLog` |
| Adapter | `LlmClient` with `GeminiClient` / `OllamaClient`; `WeatherService` with `OpenMeteoWeather` |
| Facade | `PlannerFacade`, used by both the GUI and the CLI |
| MVC | `Workspace` (model), `MainWindow` (view), `MainController` (controller) |

The agent works in steps: the LLM answers with one JSON object (a tool call or a final answer), the agent runs the tool in Java, and the result goes back to the LLM, for at most 6 steps. Exact work (dates, free time, overlaps, deadlines, rain, the report numbers) is always done in Java.

Your data is saved in `~/.plannedagent/workspace.json` (undo history in `history.json`), and every action is written to `~/.plannedagent/activity.log`.
