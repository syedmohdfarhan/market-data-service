package com.marketdata.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketdata.dto.TickerDto;
import com.marketdata.exception.MarketDataException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
public class OkxRestService {

    private static final Logger log = LoggerFactory.getLogger(OkxRestService.class);
    private static final String TICKERS_URL =
        "https://www.okx.com/api/v5/market/tickers?instType=SPOT";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public OkxRestService(RestTemplate restTemplate, ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    public List<TickerDto> fetchTopTickers(int limit) {
        try {
            String response = restTemplate.getForObject(TICKERS_URL, String.class);
            JsonNode root = objectMapper.readTree(response);

            if (!"0".equals(root.path("code").asText())) {
                throw new MarketDataException("OKX API error: " + root.path("msg").asText());
            }

            JsonNode data = root.path("data");
            List<TickerDto> tickers = new ArrayList<>();

            for (JsonNode node : data) {
                String instId     = node.path("instId").asText();
                String last       = node.path("last").asText();
                String open24h    = node.path("open24h").asText();
                String vol24h     = node.path("vol24h").asText();
                String volCcy24h  = node.path("volCcy24h").asText();

                String change24h = "0.00";
                try {
                    BigDecimal lastBD  = new BigDecimal(last);
                    BigDecimal openBD  = new BigDecimal(open24h);
                    if (openBD.compareTo(BigDecimal.ZERO) != 0) {
                        change24h = lastBD.subtract(openBD)
                            .divide(openBD, 4, RoundingMode.HALF_UP)
                            .multiply(new BigDecimal("100"))
                            .setScale(2, RoundingMode.HALF_UP)
                            .toPlainString();
                    }
                } catch (Exception ignored) {}

                tickers.add(new TickerDto(instId, last, open24h, change24h, vol24h, volCcy24h));
            }

            // Sort by 24h volume (volCcy24h = quote currency volume) descending
            tickers.sort(Comparator.comparingDouble(
                t -> {
                    try { return -Double.parseDouble(t.volCcy24h()); }
                    catch (Exception e) { return 0.0; }
                }
            ));

            return tickers.subList(0, Math.min(limit, tickers.size()));

        } catch (MarketDataException e) {
            throw e;
        } catch (Exception e) {
            // Truncate message to avoid printing full HTML error bodies in logs
            String msg = e.getMessage();
            if (msg != null && msg.length() > 120) msg = msg.substring(0, 120) + "...";
            log.error("Failed to fetch OKX tickers: {}", msg);
            throw new MarketDataException("Failed to fetch market data from OKX");
        }
    }
}
