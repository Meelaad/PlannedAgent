package ca.yorku.plannedagent.app;

import ca.yorku.plannedagent.agent.AgentReply;
import ca.yorku.plannedagent.ai.LlmClient;
import ca.yorku.plannedagent.commands.Proposal;
import ca.yorku.plannedagent.services.JsonStorage;
import ca.yorku.plannedagent.services.OpenMeteoWeather;
import ca.yorku.plannedagent.services.WeatherService;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;

/** Persistent JSON-line adapter for one KUMA Case. */
final class EvalSession implements AutoCloseable {

    private static final Gson GSON = new Gson();
    private static final Set<String> YES = Set.of("yes", "y", "yeah", "yep", "ok", "okay", "sure", "confirm");
    private static final Set<String> SOFT_YES = Set.of("ok", "okay", "sure");
    private static final Set<String> NO = Set.of("no", "n", "nope", "nah");
    private static final Set<String> NOT = Set.of("don't", "dont", "not");
    private static final Set<String> AFTER_YOU = Set.of("showed", "shown", "proposed", "suggested");
    private static final Set<String> NOUNS = Set.of("change", "changes", "plan", "proposal");
    private static final Set<String> BEFORE_NOUN = Set.of("the", "that", "this", "your", "apply");
    private static final Set<String> NAMES_PROPOSAL = Set.of("proposal", "plan", "change", "changes", "that", "it", "one");
    private static final Set<String> FILLER = Set.of("please", "it", "that", "this", "them", "the", "change", "changes",
            "proposal", "plan", "go", "ahead", "do", "now", "and", "you", "your", "showed", "shown", "me", "proposed", "suggested", "one");
    private final Path dataDir;
    private final EvalInstrumentation instrumentation;
    private final PlannerFacade facade;

    EvalSession(LlmClient llm, WeatherService weather, Clock clock, String model, Duration budget) throws IOException {
        dataDir = Files.createTempDirectory("plannedagent-eval-");
        instrumentation = new EvalInstrumentation(model, budget);
        JsonStorage storage = new JsonStorage(dataDir.resolve("workspace.json"));
        var workspace = EvalSampleWeek.create(clock);
        storage.save(workspace);
        facade = new PlannerFacade(workspace, instrumentation.decorate(llm), storage, weather, clock,
                instrumentation::decorate);
    }

    static int runMain() {
        PrintStream replies = System.out;
        System.setOut(System.err);
        try {
            Config config = Config.load(Path.of(".env"));
            String provider = config.get("PLANNER_LLM", "gemini");
            String model = provider.equalsIgnoreCase("ollama")
                    ? config.get("OLLAMA_MODEL", "qwen3.5") : config.get("GEMINI_MODEL", "gemini-3.5-flash-lite");
            WeatherService weather = new OpenMeteoWeather(
                    config.getDouble("PLANNER_LAT", PlannerFacade.YORK_LATITUDE),
                    config.getDouble("PLANNER_LON", PlannerFacade.YORK_LONGITUDE));
            try (EvalSession session = new EvalSession(App.createLlm(config), weather, Clock.systemDefaultZone(),
                    model, Duration.ofSeconds(90))) {
                return session.run(System.in, replies);
            }
        } catch (Exception e) {
            e.printStackTrace(System.err);
            return 1;
        }
    }

    int run(InputStream input, PrintStream replies) {
        PrintStream previous = System.out;
        System.setOut(System.err);
        BufferedReader in = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(replies, true, StandardCharsets.UTF_8);
        try {
            String line;
            while ((line = in.readLine()) != null) {
                JsonObject request;
                try {
                    request = parseRequest(line);
                } catch (RuntimeException e) {
                    System.err.println("Protocol error: " + e.getMessage());
                    return 1;
                }
                JsonObject response = answer(request);
                out.println(GSON.toJson(response));
                if (out.checkError()) {
                    throw new IllegalStateException("Response pipe closed");
                }
            }
            return 0;
        } catch (Exception e) {
            e.printStackTrace(System.err);
            return 1;
        } finally {
            System.setOut(previous);
        }
    }

    private static JsonObject parseRequest(String line) {
        JsonReader reader = new JsonReader(new StringReader(line));
        reader.setStrictness(Strictness.STRICT);
        JsonObject request = JsonParser.parseReader(reader).getAsJsonObject();
        try {
            if (reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException("Extra content after JSON object");
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid JSON", e);
        }
        for (String field : Set.of("id", "input")) {
            if (!request.has(field) || !request.get(field).isJsonPrimitive()
                    || !request.getAsJsonPrimitive(field).isString()) {
                throw new IllegalArgumentException("Expected a string " + field);
            }
        }
        return request;
    }

    private JsonObject answer(JsonObject request) {
        EvalTrace trace = null;
        try {
            trace = EvalTrace.fromSettings(request.getAsJsonObject("otlp"));
        } catch (RuntimeException e) {
            System.err.println("Trace unavailable: missing or invalid OTLP settings.");
        }
        instrumentation.begin(trace);
        Span span = trace == null ? Span.getInvalid()
                : trace.tracer().spanBuilder("invoke_agent PlannedAgent").startSpan();
        span.setAttribute("gen_ai.operation.name", "invoke_agent");
        String output;
        try (Scope ignored = span.makeCurrent()) {
            output = handle(request.get("input").getAsString());
        } catch (Exception e) {
            e.printStackTrace(System.err);
            span.setStatus(StatusCode.ERROR);
            output = "Sorry, something went wrong: " + (e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            span.end();
        }
        boolean exported = false;
        if (trace != null) {
            try {
                trace.requireDelivered();
                exported = true;
            } catch (RuntimeException e) {
                System.err.println("Trace export incomplete; returning the actual answer.");
            } finally {
                try {
                    trace.close();
                } catch (RuntimeException e) {
                    exported = false;
                    System.err.println("Trace cleanup failed.");
                }
            }
        }
        JsonObject response = new JsonObject();
        response.add("id", request.get("id"));
        response.addProperty("output", output);
        response.addProperty("telemetry_export_ok", exported);
        return response;
    }

    private String handle(String message) {
        Boolean confirmed = facade.getPending() == null ? null : confirmation(message);
        if (confirmed != null) {
            String result;
            try {
                if (confirmed) {
                    result = facade.applyProposal() + ".";
                } else {
                    facade.discardProposal();
                    result = "Discarded.";
                }
            } catch (IllegalStateException e) {
                result = "The change was not applied: " + e.getMessage();
            }
            facade.recordExchange(message, result);
            return result;
        }
        AgentReply reply = facade.chat(message);
        Proposal proposal = reply.proposal;
        if (proposal == null) {
            return reply.text;
        }
        if (proposal.isEmpty()) {
            facade.discardProposal();
            return reply.text + "\n" + proposal.getSummary();
        }
        if (proposal.hasConflicts()) {
            facade.discardProposal();
            return reply.text + "\n" + proposal.getSummary()
                    + "\nThis proposal has conflicts, so it cannot be applied. Discarded.";
        }
        return reply.text + "\n" + proposal.getSummary()
                + "\nReply yes to apply it, or no to discard it.";
    }

    /**
     * True for a clear yes like "Yes, please apply it", false for a clear no like "No, don't apply that",
     * null for questions, mixed answers and anything else, which then go to the agent.
     * Text after a line starting with "Quoted material:" is ignored. Any other quoted text (code, "> " lines, double quotes)
     * means the message is not a plain yes or no, so it goes to the agent.
     */
    static Boolean confirmation(String message) {
        String own = ownWords(message);
        String text = own.toLowerCase(Locale.ROOT).replace('\u2019', '\'').replaceAll("[^a-z' ]", " ").replaceAll("\\s+", " ").strip();
        String[] words = text.split("\\s+");
        if (own.contains("?") || text.isEmpty() || words.length > 10 || text.contains("not now")) {
            return null;
        }
        boolean yes = false;
        boolean softYes = false;
        boolean refuse = false;
        boolean apply = false;
        boolean discard = false;
        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            int before = i - 1;
            while (before >= 0 && Set.of("please", "go", "ahead", "and").contains(words[before])) {
                before--;
            }
            boolean negated = before >= 0 && NOT.contains(words[before]);
            if (NO.contains(word) || NOT.contains(word)) {
                refuse = true;
            } else if (word.equals("discard") || word.equals("cancel")) {
                if (negated) {
                    return null;
                }
                discard = true;
            } else if (word.equals("apply")) {
                apply = apply || !negated;
            } else if (YES.contains(word)) {
                if (negated && !word.equals("confirm")) {
                    return null;
                }
                if (SOFT_YES.contains(word)) {
                    softYes = true;
                } else {
                    yes = yes || !negated;
                }
            } else if (word.equals("you") && (i == 0 || !NAMES_PROPOSAL.contains(words[i - 1]))) {
                return null;
            } else if (NOUNS.contains(word) && (i == 0 || !BEFORE_NOUN.contains(words[i - 1]))) {
                return null;
            } else if (AFTER_YOU.contains(word) && (i == 0 || !words[i - 1].equals("you"))) {
                return null;
            } else if (word.equals("me") && (i == 0 || !AFTER_YOU.contains(words[i - 1]))) {
                return null;
            } else if (word.equals("do")) {
                if (i + 1 == words.length || !Set.of("it", "not").contains(words[i + 1])) {
                    return null;
                }
                yes = yes || (words[i + 1].equals("it") && !negated);
            } else if (word.equals("go")) {
                if (i + 1 == words.length || !words[i + 1].equals("ahead")) {
                    return null;
                }
                yes = yes || !negated;
            } else if (word.equals("ahead") && (i == 0 || !words[i - 1].equals("go"))) {
                return null;
            } else if (word.equals("one") && (i == 0 || !Set.of("the", "that", "this").contains(words[i - 1]))) {
                return null;
            } else if (word.equals("now") && negated) {
                return null;
            } else if (!FILLER.contains(word)) {
                return null;
            }
        }
        if (refuse && (yes || apply)) {
            return null;
        }
        if (refuse || discard) {
            return Boolean.FALSE;
        }
        return yes || apply || softYes ? Boolean.TRUE : null;
    }

    static String ownWords(String message) {
        if (message == null) {
            return "";
        }
        String own = message.replaceAll("(?ims)^[ \\t]*quoted material:\\s*(```|~~~).*?(\\1|\\z)", " ")
                .replaceAll("(?ims)^[ \\t]*quoted material:.*", " quoted ");
        return own.replaceAll("(?s)```.*?(```|$)", " quoted ")
                .replaceAll("(?s)~~~.*?(~~~|$)", " quoted ")
                .replaceAll("`[^`]*(`|$)", " quoted ")
                .replaceAll("(?m)^[ \\t]*>.*$", " quoted ")
                .replaceAll("[\"\u201C\u201D][^\"\u201C\u201D]*([\"\u201C\u201D]|$)", " quoted ");
    }

    PlannerFacade facade() {
        return facade;
    }

    @Override
    public void close() throws IOException {
        instrumentation.close();
        try (var paths = Files.walk(dataDir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
