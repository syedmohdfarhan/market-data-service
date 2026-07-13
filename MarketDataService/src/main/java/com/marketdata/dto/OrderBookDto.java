package com.marketdata.dto;

import java.util.List;

public record OrderBookDto(
    String instId,
    List<OrderBookLevel> bids,
    List<OrderBookLevel> asks,
    long timestamp
) {}
