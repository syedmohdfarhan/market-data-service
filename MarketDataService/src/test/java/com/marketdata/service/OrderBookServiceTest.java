package com.marketdata.service;

import com.marketdata.dto.OrderBookDto;
import com.marketdata.dto.OrderBookLevel;
import com.marketdata.model.OrderBook;
import com.marketdata.websocket.ClientBroadcastService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderBookServiceTest {

    @Mock
    private ClientBroadcastService broadcaster;

    private OrderBookService orderBookService;

    @BeforeEach
    void setUp() {
        orderBookService = new OrderBookService(broadcaster);
    }

    @Test
    void handleSnapshot_createsBookAndBroadcasts() {
        List<List<String>> bids = List.of(List.of("30000", "1.5", "0", "1"));
        List<List<String>> asks = List.of(List.of("30001", "1.0", "0", "1"));

        orderBookService.handleSnapshot("BTC-USDT", bids, asks, 1000L);

        verify(broadcaster, times(1)).broadcastOrderBook(any(OrderBookDto.class));
        assertTrue(orderBookService.getCurrentBook("BTC-USDT").isPresent());
    }

    @Test
    void handleSnapshot_broadcastsCorrectInstId() {
        orderBookService.handleSnapshot("ETH-USDT",
            List.of(List.of("2000", "1.0", "0", "1")),
            List.of(List.of("2001", "0.5", "0", "1")), 1000L);

        ArgumentCaptor<OrderBookDto> captor = ArgumentCaptor.forClass(OrderBookDto.class);
        verify(broadcaster).broadcastOrderBook(captor.capture());
        assertEquals("ETH-USDT", captor.getValue().instId());
    }

    @Test
    void handleDelta_unknownInstId_doesNotBroadcast() {
        orderBookService.handleDelta("UNKNOWN-USDT",
            List.of(List.of("100", "1.0", "0", "1")), List.of(), 1000L);

        verify(broadcaster, never()).broadcastOrderBook(any());
    }

    @Test
    void handleDelta_appliesDeltaAndBroadcasts() {
        orderBookService.handleSnapshot("BTC-USDT",
            List.of(List.of("30000", "1.0", "0", "1")), List.of(), 1000L);

        orderBookService.handleDelta("BTC-USDT",
            List.of(List.of("30000", "5.0", "0", "1")), List.of(), 2000L);

        // 1 from snapshot + 1 from delta
        verify(broadcaster, times(2)).broadcastOrderBook(any());
    }

    @Test
    void getCurrentBook_returnsEmptyForUnknownInstId() {
        Optional<OrderBook> result = orderBookService.getCurrentBook("UNKNOWN");
        assertTrue(result.isEmpty());
    }

    @Test
    void removeBook_removesFromInternalMap() {
        orderBookService.handleSnapshot("BTC-USDT",
            List.of(List.of("30000", "1.0", "0", "1")), List.of(), 1000L);

        orderBookService.removeBook("BTC-USDT");

        assertTrue(orderBookService.getCurrentBook("BTC-USDT").isEmpty());
    }

    @Test
    void handleSnapshot_multipleInstIds_trackedIndependently() {
        orderBookService.handleSnapshot("BTC-USDT",
            List.of(List.of("30000", "1.0", "0", "1")), List.of(), 1000L);
        orderBookService.handleSnapshot("ETH-USDT",
            List.of(List.of("2000", "1.0", "0", "1")), List.of(), 1000L);

        assertTrue(orderBookService.getCurrentBook("BTC-USDT").isPresent());
        assertTrue(orderBookService.getCurrentBook("ETH-USDT").isPresent());
        verify(broadcaster, times(2)).broadcastOrderBook(any());
    }
}
