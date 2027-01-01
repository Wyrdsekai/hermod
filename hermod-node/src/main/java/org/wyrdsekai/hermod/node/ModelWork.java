package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;
import org.wyrdsekai.hermod.nats.Carriers;

import java.io.IOException;
import java.util.List;

/**
 * Has a model answer what was let in for it: a plain question ({@link #CHAT}), or a whole request in the form that
 * programs use ({@link #OPENAI}). Of that only what shapes the answer is passed on, and the model is the offer's and the
 * length what the door was told, whatever the request says.
 */
final class ModelWork implements TaskExecutor {

    static final String CHAT = "inference.chat";
    static final String OPENAI = "inference.openai";
    private static final List<String> PASSED_ON = List.of("messages", "tools", "tool_choice", "parallel_tool_calls", "temperature", "top_p", "top_k", "min_p", "seed", "stop",
        "presence_penalty", "frequency_penalty", "repeat_penalty", "response_format", "chat_template_kwargs", "reasoning_effort");

    private final Lending lending;

    ModelWork(Lending lending) { this.lending = lending; }

    @Override
    public boolean handles(String taskType) { return taskType.equals(CHAT) || taskType.equals(OPENAI); }

    @Override
    public TaskResult execute(Job job) {
        var e = job.request();
        var id = e.envelopeId();
        if (e.tokenBudget() <= 0) return TaskResult.notBegun(id, "a model needs to be told how much it may write");
        ObjectNode body;
        try {
            body = e.taskType().equals(CHAT) ? question(e.params().getOrDefault("system", ""), e.params().getOrDefault("prompt", "")) : chosen(e.params().getOrDefault("body", ""));
        } catch (IOException | IllegalArgumentException wrong) {
            return TaskResult.notBegun(id, wrong.getMessage());
        }
        if (!e.params().getOrDefault("model", job.offer().what()).equals(job.offer().what())) return TaskResult.notBegun(id, "this offer is another model");
        body.put("model", job.offer().what()).put("max_tokens", e.tokenBudget()).put("stream", false);
        body.remove("stream_options");
        // Whoever asked to read along is handed what the model writes as it writes it: the words of a plain question,
        // and for a request in the usual form each change as it stands there. The answer is the whole either way.
        boolean words = e.taskType().equals(CHAT);
        var a = lending.answer(job.offer(), server -> !job.wantsPieces() ? server.chat(body, Carriers.LONGEST_WORK, job::onCancel)
            : server.chat(body, Carriers.LONGEST_WORK, job::onCancel, delta -> job.piece(words ? delta.path("content").asText("") : delta.toString())));
        if (a.said() == null) return a.begun() ? TaskResult.fail(id, a.error()) : TaskResult.notBegun(id, a.error());
        long tokens = a.said().path("usage").path("total_tokens").asLong(-1);
        if (e.taskType().equals(CHAT)) {
            var text = a.said().path("choices").path(0).path("message").path("content").asText("");
            return text.isBlank() ? new TaskResult(id, false, "", "the model wrote nothing; it may need to be allowed more", tokens) : TaskResult.ok(id, text, tokens);
        }
        var out = LlamaSwap.JSON.createObjectNode().put("id", "chatcmpl-" + id).put("object", "chat.completion").put("created", a.said().path("created").asLong()).put("model", job.offer().what());
        out.set("choices", a.said().path("choices")); // not its other fields: they tell of paths and speeds on this machine
        out.set("usage", a.said().path("usage"));
        return TaskResult.ok(id, out.toString(), tokens);
    }

    private static ObjectNode question(String system, String prompt) {
        var body = LlamaSwap.JSON.createObjectNode();
        var messages = body.putArray("messages");
        if (!system.isBlank()) messages.addObject().put("role", "system").put("content", system);
        messages.addObject().put("role", "user").put("content", prompt);
        return body;
    }

    static ObjectNode chosen(String text) throws IOException {
        JsonNode asked;
        try { asked = LlamaSwap.JSON.readTree(text); } catch (IOException e) { throw new IOException("the request is not JSON"); }
        if (asked == null || !asked.path("messages").isArray() || asked.path("messages").isEmpty()) throw new IllegalArgumentException("the request has no messages");
        for (var m : asked.path("messages")) for (var part : m.path("content")) {
            // The model server would fetch any other address itself, from inside this house.
            for (var field : List.of("image_url", "video_url", "audio_url", "input_audio", "file")) {
                var media = part.path(field);
                var link = media.isTextual() ? media.asText() : media.path("url").asText("");
                if (part.has(field) && !link.isEmpty() && !link.startsWith("data:")) throw new IllegalArgumentException("pictures and other media come with the request, as data, and not as an address");
            }
        }
        var body = LlamaSwap.JSON.createObjectNode();
        for (var f : PASSED_ON) if (asked.has(f)) body.set(f, asked.get(f));
        return body;
    }
}
