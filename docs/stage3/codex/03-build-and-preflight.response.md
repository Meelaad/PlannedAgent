Both Maven builds passed. **Docker builds and preflights were blocked by Windows access permissions in this session.** No source files changed, and no API keys were inspected or supplied to Docker.

The initial wrapper command failed before Maven started:

```powershell
& 'C:\Users\<me>\IdeaProjects\PlannedAgent\mvnw.cmd' -f java-example/pom.xml package
```

Last output:
```text
Cannot index into a null array.
Cannot start maven from wrapper
```

I used this build-only workaround, without editing the wrapper:

```powershell
# From PlannedAgent
New-Item -ItemType Directory -Path target/tmp -Force | Out-Null
if (-not (Test-Path -LiteralPath target/wrapper-home)) {
    New-Item -ItemType Junction -Path target/wrapper-home -Target C:\Users\<me>\.m2 | Out-Null
}
subst P: C:\Users\<me>\IdeaProjects\PlannedAgent
subst Q: C:\Users\<me>\IdeaProjects\KUMA-Java
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot'
$env:MAVEN_USER_HOME='P:\target\wrapper-home'
$env:MAVEN_ARGS='-Dmaven.repo.local=P:/target/maven-repository -DargLine=-Djava.io.tmpdir=P:/target/tmp'
$env:MAVEN_OPTS='-Djava.io.tmpdir=P:/target/tmp'
```

For the calculator:

```powershell
Set-Location Q:\course-demo
& 'P:\mvnw.cmd' -f java-example/pom.xml package
Copy-Item java-example/target/my-agent.jar my-agent.jar
New-Item -ItemType Directory -Path results -Force | Out-Null
docker build -t java-agent-eval:course .

$env:PREFLIGHT_MOCK_MODEL = '1'
$env:PREFLIGHT_EXPECTED = '["391","782"]'
docker run --rm -e PREFLIGHT_MOCK_MODEL -e PREFLIGHT_EXPECTED --mount "type=bind,source=$($PWD.Path)/results,target=/results" java-agent-eval:course python preflight.py
```

Maven’s final lines:
```text
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
[INFO] Total time:  38.422 s
[INFO] Finished at: 2026-12-15T15:52:12-05:00
```

For PlannedAgent, using the same build environment:

```powershell
Set-Location P:\
.\mvnw.cmd -q package
Copy-Item target\plannedagent.jar kuma\my-agent.jar
New-Item -ItemType Directory -Path kuma\results -Force | Out-Null

Set-Location C:\Users\<me>\IdeaProjects\PlannedAgent\kuma
docker build -t java-agent-eval:course .

$env:PREFLIGHT_INPUTS = '["What is due this week?", "Plan my week please", "yes"]'
docker run --rm -e PREFLIGHT_INPUTS --mount "type=bind,source=$($PWD.Path)/results,target=/results" java-agent-eval:course python preflight.py
```

PlannedAgent packaging exited **0**. Surefire reports show **217 tests, zero failures, zero errors, zero skipped**. Its final output was expected test diagnostics:

```text
Trace unavailable: missing or invalid OTLP settings.
An observer failed on AGENT: java.lang.IllegalStateException: boom
The undo history could not be read and was reset: Unknown command type 'teleport'
```

Both jar copies matched their build outputs. Copy and directory commands produced no output.

Both Docker builds exited **1**, ending with:

```text
ERROR: CreateFile C:\Users\<me>\.docker\buildx\instances: Access is denied.
```

Both preflight commands exited **1**, with:

```text
WARNING: Error loading config file: open C:\Users\<me>\.docker\config.json: Access is denied.
permission denied while trying to connect to the docker API at npipe:////./pipe/docker_engine
```

I also checked the standard Docker Desktop Linux pipe directly; access was denied there too.

**Neither preflight started**, so neither PASS line was produced. `check_trace` never ran: trace counts and capture notes are unavailable for calculator inputs 1–2 and PlannedAgent inputs 1–3. These Docker commands need a PowerShell session with access to Docker Desktop.