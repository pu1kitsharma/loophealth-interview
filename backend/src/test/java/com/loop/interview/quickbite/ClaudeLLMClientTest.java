package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClaudeLLMClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ClaudeLLMClient client = new ClaudeLLMClient(json, "unused", "opus");

    @Test void acceptsOnlyOneStrictStep() throws Exception {
        String step = """
            {"text":"Checking your order","tool":"get_orders","args":{"order_id":"O101"}}
            """;
        assertEquals("get_orders", client.parse(envelope(step)).tool());
        for (var bad : new String[]{step + step, "not JSON", step.replace("\"args\"", "\"extra\":1,\"args\""),
            step.replace("\"O101\"", "\"O101\",\"order_id\":\"O102\"")})
            assertThrows(IOException.class, () -> client.parse(envelope(bad)));
    }

    private byte[] envelope(String step) throws IOException {
        return json.writeValueAsBytes(Map.of("subtype", "success", "result", step));
    }
}
