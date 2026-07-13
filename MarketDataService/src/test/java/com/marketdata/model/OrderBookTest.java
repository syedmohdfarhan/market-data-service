package com.marketdata.model;

import com.marketdata.dto.OrderBookDto;
import com.marketdata.dto.OrderBookLevel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrderBookTest {

    private OrderBook orderBook;

    @BeforeEach
    void setUp() {
        orderBook = new OrderBook("BTC-USDT");
    }

    @Test
    void applySnapshot_populatesBidsAndAsks() {
        List<List<String>> bids = List.of(
            List.of("30000", "1.5", "0", "1"),
            List.of("29999", "2.0", "0", "1")
        );
        List<List<String>> asks = List.of(
            List.of("30001", "1.0", "0", "1"),
            List.of("30002", "0.5", "0", "1")
        );

        orderBook.applySnapshot(bids, asks, 1000L);
        OrderBookDto dto = orderBook.toDto(15);

        assertEquals("BTC-USDT", dto.instId());
        assertEquals(2, dto.bids().size());
        assertEquals(2, dto.asks().size());
        assertEquals(1000L, dto.timestamp());
    }

    @Test
    void applySnapshot_bidsOrderedHighestFirst() {
        List<List<String>> bids = List.of(
            List.of("29999", "1.0", "0", "1"),
            List.of("30000", "2.0", "0", "1"),
            List.of("29998", "0.5", "0", "1")
        );

        orderBook.applySnapshot(bids, List.of(), 1000L);
        OrderBookDto dto = orderBook.toDto(15);

        assertEquals("30000", dto.bids().get(0).price());
        assertEquals("29999", dto.bids().get(1).price());
        assertEquals("29998", dto.bids().get(2).price());
    }

    @Test
    void applySnapshot_asksOrderedLowestFirst() {
        List<List<String>> asks = List.of(
            List.of("30002", "1.0", "0", "1"),
            List.of("30001", "2.0", "0", "1"),
            List.of("30003", "0.5", "0", "1")
        );

        orderBook.applySnapshot(List.of(), asks, 1000L);
        OrderBookDto dto = orderBook.toDto(15);

        assertEquals("30001", dto.asks().get(0).price());
        assertEquals("30002", dto.asks().get(1).price());
        assertEquals("30003", dto.asks().get(2).price());
    }

    @Test
    void applySnapshot_replacesExistingBook() {
        List<List<String>> firstBids = List.of(List.of("30000", "1.0", "0", "1"));
        orderBook.applySnapshot(firstBids, List.of(), 1000L);

        List<List<String>> newBids = List.of(List.of("31000", "2.0", "0", "1"));
        orderBook.applySnapshot(newBids, List.of(), 2000L);

        OrderBookDto dto = orderBook.toDto(15);
        assertEquals(1, dto.bids().size());
        assertEquals("31000", dto.bids().get(0).price());
    }

    @Test
    void applyDelta_updateExistingLevel() {
        orderBook.applySnapshot(
            List.of(List.of("30000", "1.0", "0", "1")), List.of(), 1000L);

        // Update size at 30000
        orderBook.applyDelta(
            List.of(List.of("30000", "5.0", "0", "1")), List.of(), 2000L);

        OrderBookDto dto = orderBook.toDto(15);
        assertEquals("5.0", dto.bids().get(0).size());
    }

    @Test
    void applyDelta_sizeZeroRemovesLevel() {
        orderBook.applySnapshot(
            List.of(
                List.of("30000", "1.0", "0", "1"),
                List.of("29999", "2.0", "0", "1")
            ), List.of(), 1000L);

        // Delete 30000 (size = 0)
        orderBook.applyDelta(
            List.of(List.of("30000", "0", "0", "1")), List.of(), 2000L);

        OrderBookDto dto = orderBook.toDto(15);
        assertEquals(1, dto.bids().size());
        assertEquals("29999", dto.bids().get(0).price());
    }

    @Test
    void applyDelta_addNewLevel() {
        orderBook.applySnapshot(
            List.of(List.of("30000", "1.0", "0", "1")), List.of(), 1000L);

        orderBook.applyDelta(
            List.of(List.of("30001", "3.0", "0", "1")), List.of(), 2000L);

        // bids are highest-first: 30001 should be first
        OrderBookDto dto = orderBook.toDto(15);
        assertEquals(2, dto.bids().size());
        assertEquals("30001", dto.bids().get(0).price());
    }

    @Test
    void toDto_respectsDepthLimit() {
        List<List<String>> bids = List.of(
            List.of("30005", "1.0", "0", "1"),
            List.of("30004", "1.0", "0", "1"),
            List.of("30003", "1.0", "0", "1"),
            List.of("30002", "1.0", "0", "1"),
            List.of("30001", "1.0", "0", "1")
        );
        orderBook.applySnapshot(bids, List.of(), 1000L);

        OrderBookDto dto = orderBook.toDto(3);

        assertEquals(3, dto.bids().size());
        assertEquals("30005", dto.bids().get(0).price());
    }

    @Test
    void getInstId_returnsCorrectId() {
        assertEquals("BTC-USDT", orderBook.getInstId());
    }
}
