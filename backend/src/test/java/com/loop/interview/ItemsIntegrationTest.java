package com.loop.interview;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:postgresql://localhost:5433/loop_java_test")
@AutoConfigureMockMvc
class ItemsIntegrationTest {
    @Autowired MockMvc api;
    @Autowired ObjectMapper json;

    @Test void crudAndValidation() throws Exception {
        api.perform(post("/api/items").contentType("application/json").content("{\"name\":\" \"}"))
            .andExpect(status().isBadRequest());
        var result = api.perform(post("/api/items").contentType("application/json")
            .content("{\"name\":\"Interview test\",\"description\":\"CRUD\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("todo")).andReturn();
        String id = json.readTree(result.getResponse().getContentAsString()).get("id").asText();
        try {
            api.perform(get("/api/items/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Interview test"));
            api.perform(patch("/api/items/" + id).contentType("application/json").content("{\"status\":\"done\",\"description\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("done"));
            api.perform(get("/api/items?q=Interview&status=done")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
            api.perform(patch("/api/items/" + id).contentType("application/json").content("{\"status\":\"invalid\"}"))
                .andExpect(status().isBadRequest());
            api.perform(get("/api/items?limit=0")).andExpect(status().isBadRequest());
            api.perform(get("/api/items/not-a-uuid")).andExpect(status().isBadRequest());
        } finally { api.perform(delete("/api/items/" + id)).andExpect(status().isNoContent()); }
        api.perform(get("/api/items/" + id)).andExpect(status().isNotFound());
        api.perform(delete("/api/items/" + id)).andExpect(status().isNotFound());
    }
}
