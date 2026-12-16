package ca.yorku.plannedagent.app;

import ca.yorku.plannedagent.ai.LlmClient;
import ca.yorku.plannedagent.ai.LlmException;
import ca.yorku.plannedagent.ai.LlmRequest;
import ca.yorku.plannedagent.agent.Tool;
import ca.yorku.plannedagent.agent.ToolResult;
import ca.yorku.plannedagent.model.Workspace;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Decorates evaluation calls without coupling the agent to telemetry. */
final class EvalInstrumentation implements AutoCloseable {

    private static final Gson GSON = new Gson();
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "eval-llm");
        thread.setDaemon(true);
        return thread;
    });
    private final String model;
    private final Duration budget;
    private long deadline;
    private EvalTrace trace;

    EvalInstrumentation(String model, Duration budget) {
        this.model = model;
        this.budget = budget;
    }

    void begin(EvalTrace trace) {
        this.trace = trace;
        deadline = System.nanoTime() + budget.toNanos();
    }

    LlmClient decorate(LlmClient delegate) {
        LlmClient budgeted = withBudget(delegate);
        return request -> complete(budgeted, request, trace);
    }

    private LlmClient withBudget(LlmClient delegate) {
        return request -> {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new LlmException("The 90 second LLM budget was exhausted");
            }
            Context parent = Context.current();
            Future<String> call = executor.submit(() -> {
                try (Scope ignored = parent.makeCurrent()) {
                    return delegate.complete(request);
                }
            });
            try {
                return call.get(remaining, TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                call.cancel(true);
                throw new LlmException("The 90 second LLM budget was exhausted", e);
            } catch (InterruptedException e) {
                call.cancel(true);
                Thread.currentThread().interrupt();
                throw new LlmException("The LLM call was interrupted", e);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof RuntimeException cause) {
                    throw cause;
                }
                if (e.getCause() instanceof Error cause) {
                    throw cause;
                }
                throw new LlmException("The LLM call failed", e.getCause());
            }
        };
    }

    private String complete(LlmClient delegate, LlmRequest request, EvalTrace currentTrace) {
        if (currentTrace == null) {
            return delegate.complete(request);
        }
        Span span = currentTrace.tracer().spanBuilder("chat " + model).startSpan();
        span.setAttribute("gen_ai.operation.name", "chat");
        span.setAttribute("gen_ai.request.model", model);
        JsonArray messages = new JsonArray();
        messages.add(message("system", request.system));
        for (String entry : request.messages) {
            int separator = entry.indexOf(": ");
            String role = separator < 0 ? "user" : entry.substring(0, separator);
            messages.add(message(role.equals("agent") ? "assistant" : role,
                    separator < 0 ? entry : entry.substring(separator + 2)));
        }
        span.setAttribute("gen_ai.input.messages", messages.toString());
        try (Scope ignored = span.makeCurrent()) {
            String answer = delegate.complete(request);
            JsonArray output = new JsonArray();
            output.add(message("assistant", answer));
            span.setAttribute("gen_ai.output.messages", output.toString());
            return answer;
        } catch (RuntimeException e) {
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
        }
    }

    Tool decorate(Tool delegate) {
        return new Tool() {
            @Override
            public String name() {
                return delegate.name();
            }

            @Override
            public String description() {
                return delegate.description();
            }

            @Override
            public ToolResult run(Map<String, String> args, Workspace workspace) {
                if (trace == null) {
                    return delegate.run(args, workspace);
                }
                Span span = trace.tracer().spanBuilder("execute_tool " + name()).startSpan();
                span.setAttribute("gen_ai.operation.name", "execute_tool");
                span.setAttribute("gen_ai.tool.name", name());
                span.setAttribute("gen_ai.tool.call.arguments", GSON.toJson(args));
                try (Scope ignored = span.makeCurrent()) {
                    ToolResult result = delegate.run(args, workspace);
                    span.setAttribute("gen_ai.tool.call.result", result.text);
                    if (!result.ok) {
                        span.setStatus(StatusCode.ERROR);
                    }
                    return result;
                } catch (RuntimeException e) {
                    span.setAttribute("gen_ai.tool.call.result", String.valueOf(e.getMessage()));
                    span.setStatus(StatusCode.ERROR);
                    throw e;
                } finally {
                    span.end();
                }
            }
        };
    }

    private static JsonObject message(String role, String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", content);
        return message;
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
