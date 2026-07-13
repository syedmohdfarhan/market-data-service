package com.marketdata.dto;

public record TickerDto(
    String instId,
    String last,
    String open24h,
    String change24h,
    String vol24h,
    String volCcy24h
) {}
