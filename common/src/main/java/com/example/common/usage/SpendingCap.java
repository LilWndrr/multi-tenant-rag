package com.example.common.usage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

// What the whole platform may spend on models in a UTC day, all clients together (docs/decisions.md, Task 46).
// Asked before work starts (a question, a document), not before each model call: what has started may finish.
@Component
public class SpendingCap {

    private final JdbcClient jdbc;
    private final BigDecimal usdPerDay;

    public SpendingCap(JdbcClient jdbc, @Value("${rag.limits.platform-usd-per-day}") BigDecimal usdPerDay) {
        this.jdbc = jdbc;
        this.usdPerDay = usdPerDay;
    }

    public boolean reached() {
        return jdbc.sql("""
                        select coalesce(sum(cost_usd), 0) >= :cap from usage_daily
                        where day = (now() at time zone 'UTC')::date
                        """)
                .param("cap", usdPerDay).query(Boolean.class).single();
    }
}
