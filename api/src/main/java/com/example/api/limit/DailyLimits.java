package com.example.api.limit;

import com.example.common.usage.SpendingCap;    
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

// How much may be used in a UTC day, asked before each question (docs/decisions.md, Task 46). Counted from
// usage_daily in Postgres, so it holds when Redis is down, unlike the rate limits.
// A client that pays with its own provider key has neither limit (Task 47).
@Component
public class DailyLimits {

    private final JdbcClient jdbc;
    private final SpendingCap spendingCap;
    private final long defaultTokens;

    public DailyLimits(JdbcClient jdbc, SpendingCap spendingCap,
                       @Value("${rag.limits.tenant-tokens-per-day}") long defaultTokens) {
        this.jdbc = jdbc;
        this.spendingCap = spendingCap;
        this.defaultTokens = defaultTokens;
    }

    public void check(UUID tenantId) {
        if (quotaReached(tenantId)) {
            throw new DailyLimitException("daily_quota_reached", "This client's questions for today are used up.");
        }
        if (spendingCap.reachedFor(tenantId)) {
            throw new DailyLimitException("spending_limit_reached", "The platform's budget for today is used up.");
        }
    }

    // Only the answer model's tokens: they are nearly all of a question's, and a client's uploads shouldn't silence
    // its chat. The spending cap covers everything.
    private boolean quotaReached(UUID tenantId) {
        return jdbc.sql("""
                        select coalesce(sum(u.input_tokens + u.output_tokens), 0) >= coalesce(t.daily_token_quota, :default)
                            and not exists (select from client_provider_keys k where k.tenant_id = t.id)
                        from tenants t
                        left join usage_daily u on u.tenant_id = t.id and u.purpose = 'answer' and not u.own_key
                            and u.day = (now() at time zone 'UTC')::date
                        where t.id = :tenant
                        group by t.id
                        """)
                .param("default", defaultTokens).param("tenant", tenantId).query(Boolean.class).single();
    }
}
