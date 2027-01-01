package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The model's answer has a bound, and no form of a media part makes the model server fetch an address. */
class AModelAnswerIsBoundedAndMediaComeAsDataTest {

    @Test
    void a_streamed_answer_that_grows_past_the_bound_is_stopped() throws Exception {
        var whole = new LlamaSwap.Whole();
        var first = LlamaSwap.JSON.readTree("{\"choices\":[{\"index\":0,\"delta\":{\"content\":\"é\"}}]}");
        for (int i = 0; i < LlamaSwap.LARGEST_ANSWER / 2; i++) whole.take(first);
        assertThatThrownBy(() -> whole.take(first)).hasMessage("the model's answer is too large; ask for less");
    }

    @Test
    void a_whole_answer_is_read_only_up_to_the_bound() throws Exception {
        var http = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/v1/chat/completions", x -> {
            try (x) {
                x.getRequestBody().readAllBytes();
                var body = ("{\"choices\":[{\"message\":{\"content\":\"" + "x".repeat(LlamaSwap.LARGEST_ANSWER) + "\"}}]}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                x.sendResponseHeaders(200, body.length);
                x.getResponseBody().write(body);
            }
        });
        http.start();
        try {
            var server = new LlamaSwap("http://127.0.0.1:" + http.getAddress().getPort());
            var body = LlamaSwap.JSON.createObjectNode().put("model", "small");
            body.putArray("messages").addObject().put("role", "user").put("content", "hello");
            var answer = server.chat(body, java.time.Duration.ofSeconds(5), stop -> { });
            assertThat(answer.said()).isNull();
            assertThat(answer.begun()).isTrue();
            assertThat(answer.error()).isEqualTo("the model's answer is too large; ask for less");
        } finally {
            http.stop(0);
        }
    }

    @Test
    void scalar_media_addresses_are_refused_and_scalar_data_is_kept() throws Exception {
        for (var field : List.of("image_url", "video_url", "audio_url", "input_audio", "file")) {
            var remote = "{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"" + field + "\",\"" + field + "\":\"http://10.0.0.1/private\"}]}]}";
            assertThatThrownBy(() -> ModelWork.chosen(remote)).as(field).hasMessageContaining("media come with the request");
            var data = "{\"model\":\"small\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"" + field + "\",\"" + field + "\":\"data:image/png;base64,AAAA\"}]}]}";
            assertThat(ModelWork.chosen(data).path("messages").path(0).path("content").path(0).path(field).asText()).isEqualTo("data:image/png;base64,AAAA");
        }
    }

    @Test
    void a_single_oversized_stream_line_is_stopped_before_parsing() throws Exception {
        var http = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/v1/chat/completions", x -> {
            try (x) {
                x.getRequestBody().readAllBytes();
                x.getResponseHeaders().set("Content-Type", "text/event-stream");
                x.sendResponseHeaders(200, 0);
                var out = x.getResponseBody();
                out.write("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                byte[] block = "x".repeat(65_536).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                try {
                    for (int i = 0; i < 80; i++) out.write(block);
                } catch (java.io.IOException ignored) { /* client stopped reading at the bound */ }
            }
        });
        http.start();
        try {
            var server = new LlamaSwap("http://127.0.0.1:" + http.getAddress().getPort());
            var body = LlamaSwap.JSON.createObjectNode().put("model", "small");
            body.putArray("messages").addObject().put("role", "user").put("content", "hello");
            var answer = server.chat(body, java.time.Duration.ofSeconds(5), stop -> { }, delta -> { });
            assertThat(answer.said()).isNull();
            assertThat(answer.error()).isEqualTo("the model's answer is too large; ask for less");
        } finally {
            http.stop(0);
        }
    }

    @Test
    void empty_tool_call_deltas_cannot_grow_past_the_bound() throws Exception {
        var whole = new LlamaSwap.Whole();
        for (int i = 0; i < LlamaSwap.Whole.MOST_TOOL_CALLS; i++) {
            whole.take(LlamaSwap.JSON.readTree("{\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":" + i + "}]}}]}"));
        }
        var extra = LlamaSwap.JSON.readTree("{\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":" + LlamaSwap.Whole.MOST_TOOL_CALLS + "}]}}]}");
        assertThatThrownBy(() -> whole.take(extra)).hasMessage("the model's answer is too large; ask for less");
    }
}
