package com.marketdata.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketdata.service.OrderBookService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OkxMessageHandlerTest {

    @Mock
    private OrderBookService orderBookService;

    private OkxMessageHandler handler;

    @BeforeEach
    void setUp() {
        handler = new OkxMessageHandler(orderBookService, new ObjectMapper());
    }

    @Test
    void handle_snapshotFrame_callsHandleSnapshot() {
        String json = """
            {
              "arg": { "channel": "books", "instId": "BTC-USDT" },
              "action": "snapshot",
              "data": [{
                "bids": [["30000","1.5","0","1"],["29999","2.0","0","1"]],
                "asks": [["30001","1.0","0","1"]],
                "ts": "1690000000000"
              }]
            }
            """;

        handler.handle(json);

        verify(orderBookService, times(1))
            .handleSnapshot(eq("BTC-USDT"), anyList(), anyList(), eq(1690000000000L));
        verify(orderBookService, never()).handleDelta(any(), any(), any(), anyLong());
    }

    @Test
    void handle_updateFrame_callsHandleDelta() {
        String json = """
            {
              "arg": { "channel": "books", "instId": "ETH-USDT" },
              "action": "update",
              "data": [{
                "bids": [["2000","0","0","0"]],
                "asks": [],
                "ts": "1690000001000"
              }]
            }
            """;

        handler.handle(json);

        verify(orderBookService, times(1))
            .handleDelta(eq("ETH-USDT"), anyList(), anyList(), eq(1690000001000L));
        verify(orderBookService, never()).handleSnapshot(any(), any(), any(), anyLong());
    }

    @Test
    void handle_subscribeEventFrame_doesNotCallService() {
        String json = """
            {
              "event": "subscribe",
              "arg": { "channel": "books", "instId": "BTC-USDT" }
            }
            """;

        handler.handle(json);

        verifyNoInteractions(orderBookService);
    }

    @Test
    void handle_errorEventFrame_doesNotCallService() {
        String json = """
            {
              "event": "error",
              "code": "60012",
              "msg": "Invalid request"
            }
            """;

        handler.handle(json);

        verifyNoInteractions(orderBookService);
    }

    @Test
    void handle_malformedJson_doesNotThrow() {
        assertDoesNotThrow(() -> handler.handle("{ not valid json "));
        verifyNoInteractions(orderBookService);
    }

    @Test
    void handle_emptyDataArray_doesNotCallService() {
        String json = """
            {
              "arg": { "channel": "books", "instId": "BTC-USDT" },
              "action": "snapshot",
              "data": []
            }
            """;

        handler.handle(json);

        verifyNoInteractions(orderBookService);
    }

    @Test
    void handle_snapshotFrame_parsesCorrectBidCount() {
        String json = """
            {
              "arg": { "channel": "books", "instId": "BTC-USDT" },
              "action": "snapshot",
              "data": [{
                "bids": [
                  ["30000","1.5","0","1"],
                  ["29999","2.0","0","1"],
                  ["29998","0.5","0","1"]
                ],
                "asks": [["30001","1.0","0","1"]],
                "ts": "1000"
              }]
            }
            """;

        handler.handle(json);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<List<String>>> bidsCaptor = ArgumentCaptor.forClass(List.class);
        verify(orderBookService).handleSnapshot(any(), bidsCaptor.capture(), any(), anyLong());
        assertEquals(3, bidsCaptor.getValue().size());
    }
}
