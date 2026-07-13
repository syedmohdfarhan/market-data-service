package com.marketdata.service;

import com.marketdata.dto.TickerDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MarketDataServiceTest {

    @Mock
    private OkxRestService okxRestService;

    private MarketDataService marketDataService;

    @BeforeEach
    void setUp() {
        marketDataService = new MarketDataService(okxRestService);
    }

    @Test
    void getTopTickers_returnsEmptyCacheOnInit() {
        // Before any refresh, cache is empty
        List<TickerDto> result = marketDataService.getTopTickers();
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    void refresh_populatesCache() {
        List<TickerDto> mockTickers = List.of(
            new TickerDto("BTC-USDT", "30000", "29000", "+3.45", "1000", "30000000"),
            new TickerDto("ETH-USDT", "2000",  "1900",  "+5.26", "5000", "10000000")
        );
        when(okxRestService.fetchTopTickers(20)).thenReturn(mockTickers);

        marketDataService.refresh();

        List<TickerDto> result = marketDataService.getTopTickers();
        assertEquals(2, result.size());
        assertEquals("BTC-USDT", result.get(0).instId());
    }

    @Test
    void refresh_onException_keepsStaleCacheAndDoesNotThrow() {
        // First successful refresh
        List<TickerDto> stale = List.of(
            new TickerDto("BTC-USDT", "30000", "29000", "+3.45", "1000", "30000000")
        );
        when(okxRestService.fetchTopTickers(20)).thenReturn(stale);
        marketDataService.refresh();

        // Second refresh fails
        when(okxRestService.fetchTopTickers(20)).thenThrow(new RuntimeException("OKX down"));
        assertDoesNotThrow(() -> marketDataService.refresh());

        // Cache still has stale data
        List<TickerDto> result = marketDataService.getTopTickers();
        assertEquals(1, result.size());
        assertEquals("BTC-USDT", result.get(0).instId());
    }

    @Test
    void refresh_calledMultipleTimes_updatesCache() {
        List<TickerDto> first  = List.of(new TickerDto("BTC-USDT", "30000", "29000", "+3.45", "1000", "30M"));
        List<TickerDto> second = List.of(new TickerDto("BTC-USDT", "31000", "29000", "+6.90", "1200", "32M"));

        when(okxRestService.fetchTopTickers(20)).thenReturn(first);
        marketDataService.refresh();
        assertEquals("30000", marketDataService.getTopTickers().get(0).last());

        when(okxRestService.fetchTopTickers(20)).thenReturn(second);
        marketDataService.refresh();
        assertEquals("31000", marketDataService.getTopTickers().get(0).last());
    }
}
