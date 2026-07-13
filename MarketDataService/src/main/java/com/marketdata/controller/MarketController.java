package com.marketdata.controller;

import com.marketdata.dto.ApiResponse;
import com.marketdata.dto.TickerDto;
import com.marketdata.service.MarketDataService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/market")
public class MarketController {

    private final MarketDataService marketDataService;

    public MarketController(MarketDataService marketDataService) {
        this.marketDataService = marketDataService;
    }

    @GetMapping("/tickers")
    public ResponseEntity<ApiResponse<List<TickerDto>>> getTickers() {
        List<TickerDto> tickers = marketDataService.getTopTickers();
        return ResponseEntity.ok(ApiResponse.ok(tickers));
    }
}
