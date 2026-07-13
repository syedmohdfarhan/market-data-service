package com.marketdata.controller;

import com.marketdata.dto.ApiResponse;
import com.marketdata.dto.OrderBookDto;
import com.marketdata.service.OrderBookService;
import com.marketdata.service.OkxWebSocketManager;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/orderbook")
public class OrderBookController {

    private final OkxWebSocketManager wsManager;
    private final OrderBookService orderBookService;

    public OrderBookController(OkxWebSocketManager wsManager,
                               OrderBookService orderBookService) {
        this.wsManager = wsManager;
        this.orderBookService = orderBookService;
    }

    @PostMapping("/subscribe")
    public ResponseEntity<ApiResponse<Void>> subscribe(
            @RequestBody Map<String, String> body, Principal principal) {

        String instId = body.get("instId");
        if (instId == null || instId.isBlank()) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "instId is required"));
        }
        wsManager.subscribe(instId.toUpperCase());
        return ResponseEntity.ok(ApiResponse.ok("Subscribed to " + instId));
    }

    @PostMapping("/unsubscribe")
    public ResponseEntity<ApiResponse<Void>> unsubscribe(
            @RequestBody Map<String, String> body, Principal principal) {

        String instId = body.get("instId");
        if (instId == null || instId.isBlank()) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "instId is required"));
        }
        wsManager.unsubscribe(instId.toUpperCase());
        orderBookService.removeBook(instId.toUpperCase());
        return ResponseEntity.ok(ApiResponse.ok("Unsubscribed from " + instId));
    }

    @GetMapping("/{instId}")
    public ResponseEntity<ApiResponse<OrderBookDto>> snapshot(@PathVariable String instId) {
        return orderBookService.getCurrentBook(instId.toUpperCase())
            .map(book -> ResponseEntity.ok(ApiResponse.ok(book.toDto(15))))
            .orElse(ResponseEntity.ok(ApiResponse.error(404, "No order book for " + instId)));
    }
}
