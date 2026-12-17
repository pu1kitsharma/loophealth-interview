package com.loop.interview;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ItemsController {
    private final ItemsService items;
    public ItemsController(ItemsService items) { this.items = items; }
    @GetMapping("/health")
    public Map<String, Object> health() { return items.health(); }
    @GetMapping("/items")
    public Map<String, Object> list(@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="") String status, @RequestParam(defaultValue="10") int limit,
            @RequestParam(defaultValue="0") int offset) { return items.list(q, status, limit, offset); }
    @GetMapping("/items/{id}")
    public Map<String, Object> get(@PathVariable UUID id) { return items.get(id); }
    @PostMapping("/items") @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@RequestBody Map<String, Object> body) { return items.create(body); }
    @PatchMapping("/items/{id}")
    public Map<String, Object> update(@PathVariable UUID id, @RequestBody Map<String, Object> body) { return items.update(id, body); }
    @DeleteMapping("/items/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) { items.delete(id); }
}
