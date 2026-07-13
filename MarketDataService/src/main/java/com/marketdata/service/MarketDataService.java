package com.marketdata.service;

import com.marketdata.dto.TickerDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class MarketDataService {

    private static final Logger log = LoggerFactory.getLogger(MarketDataService.class);
    private static final int TOP_N = 20;

    private final OkxRestService okxRestService;
    private final AtomicReference<List<TickerDto>> cache = new AtomicReference<>(Collections.emptyList());

    public MarketDataService(OkxRestService okxRestService) {
        this.okxRestService = okxRestService;
    }

    public List<TickerDto> getTopTickers() {
        return cache.get();
    }

    @Scheduled(fixedDelay = 10_000, initialDelay = 5_000)
    public void refresh() {
        try {
            List<TickerDto> tickers = okxRestService.fetchTopTickers(TOP_N);
            cache.set(tickers);
            log.debug("Market data cache refreshed: {} tickers", tickers.size());
        } catch (Exception e) {
            log.error("Failed to refresh market data cache: {}", e.getMessage());
            // Keep the stale cache on failure
        }
    }
}
