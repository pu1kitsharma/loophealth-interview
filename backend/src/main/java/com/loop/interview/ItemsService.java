package com.loop.interview;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@org.springframework.stereotype.Service
public class ItemsService {
    private final JdbcClient db;
    private static final Set<String> STATUSES = Set.of("todo", "in_progress", "done");
    public ItemsService(JdbcClient db) { this.db = db; }

    public Map<String, Object> health() {
        db.sql("SELECT 1").query(Integer.class).single();
        return Map.of("status", "ok", "database", "connected");
    }

    public Map<String, Object> list(String q,
            String status,
            int limit,
            int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || q.length() > 200) throw bad("Invalid pagination or search");
        if (!status.isEmpty() && !STATUSES.contains(status)) throw bad("Invalid status");
        String where = " WHERE (:status = '' OR status = :status) AND (:q = '' OR name ILIKE :search)";
        var params = Map.of("status", status, "q", q, "search", "%" + q + "%");
        var rows = db.sql("SELECT * FROM items" + where + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", limit).param("offset", offset).query().listOfRows();
        long total = db.sql("SELECT count(*) FROM items" + where).params(params).query(Long.class).single();
        return Map.of("data", rows, "total", total, "limit", limit, "offset", offset);
    }

    public Map<String, Object> get(UUID id) {
        var rows = db.sql("SELECT * FROM items WHERE id = :id").param("id", id).query().listOfRows();
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found");
        return rows.getFirst();
    }

    public Map<String, Object> create(Map<String, Object> body) {
        validate(body, true);
        return db.sql("INSERT INTO items(name, description, status) VALUES (:name, :description, :status) RETURNING *")
            .param("name", ((String) body.get("name")).trim()).param("description", body.get("description"))
            .param("status", body.getOrDefault("status", "todo")).query().singleRow();
    }

    @Transactional
    public Map<String, Object> update(UUID id, Map<String, Object> body) {
        validate(body, false);
        // Lock the row so partial updates cannot overwrite concurrent changes.
        var rows = db.sql("SELECT * FROM items WHERE id = :id FOR UPDATE").param("id", id).query().listOfRows();
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found");
        var item = rows.getFirst();
        body.forEach(item::put);
        return db.sql("UPDATE items SET name=:name, description=:description, status=:status WHERE id=:id RETURNING *")
            .param("id", id).param("name", ((String)item.get("name")).trim())
            .param("description", item.get("description")).param("status", item.get("status")).query().singleRow();
    }

    public void delete(UUID id) {
        if (db.sql("DELETE FROM items WHERE id=:id").param("id", id).update() == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found");
    }

    private static void validate(Map<String, Object> body, boolean creating) {
        if (body.isEmpty() || !Set.of("name", "description", "status").containsAll(body.keySet())) throw bad("Unknown or missing fields");
        if (creating && !body.containsKey("name")) throw bad("Name is required");
        if (body.containsKey("name") && (!(body.get("name") instanceof String s) || s.isBlank() || s.length() > 200)) throw bad("Name must contain 1–200 characters");
        if (body.containsKey("description") && body.get("description") != null && (!(body.get("description") instanceof String s) || s.length() > 5000)) throw bad("Description must be text up to 5000 characters");
        if (body.containsKey("status") && (!(body.get("status") instanceof String s) || !STATUSES.contains(s))) throw bad("Invalid status");
    }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
