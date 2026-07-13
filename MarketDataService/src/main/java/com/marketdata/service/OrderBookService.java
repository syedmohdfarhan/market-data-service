package com.marketdata.service;

import com.marketdata.model.OrderBook;
import com.marketdata.websocket.ClientBroadcastService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OrderBookService {

    private static final Logger log = LoggerFactory.getLogger(OrderBookService.class);
    private static final int DISPLAY_DEPTH = 15;

    private final Map<String, OrderBook> books = new ConcurrentHashMap<>();
    private final ClientBroadcastService broadcaster;

    public OrderBookService(ClientBroadcastService broadcaster) {
        this.broadcaster = broadcaster;
    }

    public void handleSnapshot(String instId, List<List<String>> rawBids,
                               List<List<String>> rawAsks, long ts) {
        OrderBook book = books.computeIfAbsent(instId, OrderBook::new);
        book.applySnapshot(rawBids, rawAsks, ts);
        broadcaster.broadcastOrderBook(book.toDto(DISPLAY_DEPTH));
        log.debug("Snapshot applied for {}: {} bids, {} asks", instId, rawBids.size(), rawAsks.size());
    }

    public void handleDelta(String instId, List<List<String>> rawBids,
                            List<List<String>> rawAsks, long ts) {
        OrderBook book = books.get(instId);
        if (book == null) {
            log.warn("Delta received for unknown instId: {}", instId);
            return;
        }
        book.applyDelta(rawBids, rawAsks, ts);
        broadcaster.broadcastOrderBook(book.toDto(DISPLAY_DEPTH));
    }

    public Optional<OrderBook> getCurrentBook(String instId) {
        return Optional.ofNullable(books.get(instId));
    }

    public void removeBook(String instId) {
        books.remove(instId);
        log.info("Order book removed for {}", instId);
    }
}
