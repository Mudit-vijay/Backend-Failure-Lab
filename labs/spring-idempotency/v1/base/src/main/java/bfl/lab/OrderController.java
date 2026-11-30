package bfl.lab;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Fixed API: plain text keeps the assessment transport independent of application JSON libraries. */
@RestController
public class OrderController {
    private final OrderService service;

    public OrderController(OrderService service) { this.service = service; }

    @GetMapping(value = "/ready", produces = "text/plain")
    public String ready() { return "ready"; }

    @PostMapping(value = "/orders", produces = "text/plain")
    public String create(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                         @RequestParam("item") String item, @RequestParam("quantity") int quantity) {
        return service.create(key, item, quantity).id();
    }

    @GetMapping(value = "/orders/count", produces = "text/plain")
    public String count() { return Integer.toString(service.count()); }

    @ExceptionHandler(IdempotencyConflict.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String conflict() { return "conflict"; }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String invalid() { return "invalid request"; }
}
