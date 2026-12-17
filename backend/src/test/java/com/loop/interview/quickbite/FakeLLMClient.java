package com.loop.interview.quickbite;

import java.io.IOException;
import java.util.*;

class FakeLLMClient implements LLMClient {
    final Queue<Step> script = new ArrayDeque<>();
    final List<Prompt> prompts = new ArrayList<>();

    @Override
    public Step next(Prompt prompt) throws IOException {
        prompts.add(prompt);
        if (script.isEmpty()) throw new IOException("provider failed");
        return script.remove();
    }
}
