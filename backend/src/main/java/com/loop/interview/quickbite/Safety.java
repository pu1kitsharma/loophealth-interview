package com.loop.interview.quickbite;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("quickbite")
record Safety(@Min(1) @Max(6) int maxCalls, @Positive int outputTokens,
              @Positive @Max(4096) int callOutputTokens,
              @Positive int deadlineMs, @Positive int callTimeoutMs,
              @PositiveOrZero long sessionTokens, @PositiveOrZero int messagesPerMinute,
              @NotNull @PositiveOrZero BigDecimal dailyRupees,
              @NotNull @PositiveOrZero BigDecimal rupeesPer1k, boolean manualReview) {}
