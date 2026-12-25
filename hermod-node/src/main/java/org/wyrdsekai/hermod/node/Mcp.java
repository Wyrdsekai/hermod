package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.util.Map;

/**
 * What an agent can ask, in the protocol that agents speak (MCP), over the standard input and output of a program that
 * the agent starts itself. It is asked as the agent, which has a name and a key of its own in the house, and never as the
 * person whose computer it is. It can look, have a model answer, and propose that somebody is given something; a person
 * decides about that.
 */
final class Mcp {

    /** Asks the program on this machine. */
    interface Ask { JsonNode ask(String what, Map<String, String> args) throws IOException; }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String NEWEST = "2025-06-18";
    private final String name;
    private final Ask ask;

    /** @param name the agent's name in the house */
    Mcp(String name, Ask ask) {
        this.name = name;
        this.ask = ask;
    }

    /** Answer until there is nothing more to read. */
    void serve(BufferedReader in, PrintStream out) throws IOException {
        for (var line = in.readLine(); line != null; line = in.readLine()) {
            if (line.isBlank()) continue;
            var answer = answer(line);
            if (answer != null) { out.println(JSON.writeValueAsString(answer)); out.flush(); }
        }
    }

    /** The answer to one message; null for one that wants none. */
    ObjectNode answer(String line) {
        JsonNode q;
        try { q = JSON.readTree(line); } catch (IOException e) { return error(null, -32700, "that is not JSON"); }
        var id = q.get("id");
        if (id == null) return null;
        return switch (q.path("method").asText()) {
            case "initialize" -> {
                var asked = q.path("params").path("protocolVersion").asText("");
                var r = JSON.createObjectNode().put("protocolVersion", asked.matches("20[0-9]{2}-[0-9]{2}-[0-9]{2}") && asked.compareTo(NEWEST) <= 0 ? asked : NEWEST);
                r.putObject("capabilities").putObject("tools");
                r.putObject("serverInfo").put("name", "hermod").put("version", Kind.VERSION);
                r.put("instructions", "Hermod shows what the machines of this house lend, such as graphics cards, and whether it is free. You are known here as '" + name + "'. You can look, and have a model of the house answer. You cannot give anybody access: you can propose it, and the person decides. Never ask them for their PIN.");
                yield result(id, r);
            }
            case "ping" -> result(id, JSON.createObjectNode());
            case "tools/list" -> {
                var r = JSON.createObjectNode();
                var tools = r.putArray("tools");
                tool(tools.addObject(), "house_status", "Every machine of the house that is there, and the state of each thing it lends that you may use: free, lent, busy or coming back. Busy means that the house is using it; it never says why.");
                tool(tools.addObject(), "house_updates", "Which updates wait for each machine that you may ask, and whether a restart is due. You cannot bring a machine up to date yourself; propose it with propose_change, and a person does it, at a computer or from their phone.");
                tool(tools.addObject(), "my_proposals", "What became of what you proposed in the last week: each with its number, and whether it still waits, was signed, was done, or was put away.");
                tool(tools.addObject(), "what_may_i_do", "Everything you may use in this house, in sentences, each with the reason. If something is not in here, you may not use it, and only a person can change that.");
                var ask = tools.addObject();
                tool(ask, "ask_model", "Have a model of the house answer, on whichever machine has it free. It knows nothing but what you send. It counts against what you may use in a day.");
                field(ask, "prompt", "what it is asked", true);
                field(ask, "system", "how it should behave", false);
                field(ask, "model", "a model's name; left out, any that is free", false);
                field(ask, "tokens", "the most it may write; 4096 if left out", false);
                ((ObjectNode) ask.path("annotations")).put("readOnlyHint", false).put("destructiveHint", false);
                var say = tools.addObject();
                tool(say, "ask_program", "Say something to a program of the house that answers its people, as yourself. It is told who asks. You must have been allowed to talk with it.");
                field(say, "program", "the program's name in the house", true);
                field(say, "text", "what you say to it", true);
                ((ObjectNode) say.path("annotations")).put("readOnlyHint", false).put("destructiveHint", false);
                var propose = tools.addObject();
                tool(propose, "propose_access", "Propose that somebody may use something of the house. Nothing changes by it: the person reads what it would be and signs it or not.");
                field(propose, "who", "a person, a group, or everyone", true);
                field(propose, "what", "models, cards, everything, a machine, or a machine and a kind such as desk/cards", true);
                field(propose, "when", "hours such as 'sat 18:00-23:00'; left out, always", false);
                field(propose, "for", "how long, such as 2h or 3d; left out, a year", false);
                field(propose, "tokens", "the most in a day", false);
                ((ObjectNode) propose.path("annotations")).put("readOnlyHint", false).put("destructiveHint", false);
                var change = tools.addObject();
                tool(change, "propose_change", "Propose something else that a person of the house could do: end a grant, put somebody into a group or take them out, put somebody out, renew what ends soon, invite somebody, bring a machine up to date or start it again. Nothing changes by it: a person who could do it reads what it would be, in the house's words, and signs it or does it, or does not.");
                field(change, "change", "one of: stop, group-add, group-remove, put-out, renew, invite, update, restart", true);
                field(change, "id", "for stop: the digits in front of the grant, as what_may_i_do shows them", false);
                field(change, "group", "for group-add and group-remove: the group", false);
                field(change, "person", "for group-add, group-remove and put-out: whom", false);
                field(change, "within", "for renew: what ends within so long, such as 31d", false);
                field(change, "name", "for invite: what they are to be called", false);
                field(change, "groups", "for invite: the groups to put them into, with commas", false);
                field(change, "for", "for invite: how long they may stay, such as 7d", false);
                field(change, "machine", "for update and restart: which machine", false);
                ((ObjectNode) change.path("annotations")).put("readOnlyHint", false).put("destructiveHint", false);
                yield result(id, r);
            }
            case "tools/call" -> call(id, q.path("params").path("name").asText(), q.path("params").path("arguments"));
            default -> error(id, -32601, "hermod does not know that");
        };
    }

    /** What the house said of a proposal, with the number by which my_proposals tells what became of it. */
    private static String proposed(JsonNode said) { return said.path("text").asText() + (said.has("number") ? ". Its number: " + said.path("number").asInt() : ""); }

    private static void tool(ObjectNode t, String name, String description) {
        t.put("name", name).put("description", description);
        t.putObject("inputSchema").put("type", "object").putObject("properties");
        t.putObject("annotations").put("readOnlyHint", true);
    }

    private static void field(ObjectNode t, String name, String what, boolean needed) {
        var schema = (ObjectNode) t.path("inputSchema");
        ((ObjectNode) schema.path("properties")).putObject(name).put("type", "string").put("description", what);
        if (needed) schema.withArray("required").add(name);
    }

    private ObjectNode call(JsonNode id, String tool, JsonNode arguments) {
        var args = new java.util.HashMap<String, String>();
        arguments.fields().forEachRemaining(e -> { if (!e.getValue().isNull()) args.put(e.getKey(), e.getValue().asText()); });
        args.put("as", name); // last, so that nothing that was sent takes its place
        try {
            return switch (tool) {
                case "house_updates" -> said(id, Hermod.updates(ask.ask("updates", Map.of("as", name))), false);
                case "house_status" -> said(id, Hermod.status(ask.ask("status", Map.of("as", name))), false);
                case "what_may_i_do" -> said(id, Hermod.lines(ask.ask("can", Map.of("as", name)), "nothing yet"), false);
                case "my_proposals" -> {
                    var all = new StringBuilder();
                    for (var p : ask.ask("proposed", Map.of("as", name)).path("proposed")) all.append(p.path("number").asInt()).append("  ").append(p.path("change").asText()).append("  ").append(p.path("became").asText()).append('\n');
                    yield said(id, all.isEmpty() ? "you proposed nothing in the last week" : all.toString(), false);
                }
                case "ask_model" -> said(id, ask.ask("ask", args).path("text").asText(), false);
                case "ask_program" -> { args.remove("frame"); yield said(id, ask.ask("say", args).path("text").asText(), false); }
                case "propose_access" -> { args.put("change", "allow"); yield said(id, proposed(ask.ask("propose", args)), false); }
                case "propose_change" -> {
                    if (args.getOrDefault("change", "").equals("allow")) yield error(id, -32602, "to propose that somebody may use something, there is propose_access");
                    yield said(id, proposed(ask.ask("propose", args)), false);
                }
                default -> error(id, -32602, "there is no such tool");
            };
        } catch (IllegalArgumentException | IOException e) {
            return said(id, e.getMessage(), true);
        }
    }

    private static ObjectNode said(JsonNode id, String text, boolean wrong) {
        var r = JSON.createObjectNode().put("isError", wrong);
        r.putArray("content").addObject().put("type", "text").put("text", text);
        return result(id, r);
    }

    private static ObjectNode result(JsonNode id, JsonNode r) {
        var a = JSON.createObjectNode().put("jsonrpc", "2.0");
        a.set("id", id);
        a.set("result", r);
        return a;
    }

    private static ObjectNode error(JsonNode id, int code, String why) {
        var a = JSON.createObjectNode().put("jsonrpc", "2.0");
        a.set("id", id);
        a.putObject("error").put("code", code).put("message", why);
        return a;
    }
}
