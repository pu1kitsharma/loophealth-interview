package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.List;

public interface LLMClient {
    record Turn(String message, String reply, String outcome) {}
    record Prompt(List<Turn> history, String message, List<AgentTools.Result> results, @com.fasterxml.jackson.annotation.JsonIgnore int maxOutputTokens) {}
    record Step(String text, String tool, JsonNode args) {}

    Step next(Prompt prompt) throws IOException;
}
