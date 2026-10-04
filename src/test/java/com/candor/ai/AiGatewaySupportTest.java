package com.candor.ai;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.anthropic.core.JsonValue;
import com.anthropic.core.http.Headers;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiGatewaySupportTest {

    private final Prompts prompts = new Prompts();

    @Test
    void rendersEveryPromptWithoutLeftoverPlaceholders() {
        CoverLetterOptions options = new CoverLetterOptions("warm", "short", "ro", "Ms. Ionescu", "").normalized();

        assertThat(prompts.extractJobSystem()).contains("never guess");
        assertThat(prompts.analyzeMatchSystem("en")).contains("in English").doesNotContain("{{");
        assertThat(prompts.coverLetterSystem(options))
                .contains("warm and personable").contains("150-200 words").contains("Ms. Ionescu")
                .contains("Romanian").doesNotContain("{{");
    }

    @Test
    void anUnfilledPlaceholderFailsLoudly() {
        assertThatThrownBy(() -> Prompts.render("Hi {{name}}", Map.of()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("{{name}}");
    }

    @Test
    void unknownLetterOptionsFallBackToDefaults() {
        CoverLetterOptions o = new CoverLetterOptions("sarcastic", null, "fr", null, "  notes ").normalized();

        assertThat(o).isEqualTo(new CoverLetterOptions("professional", "standard", "auto", "", "notes"));
    }

    @Test
    void classifiesRateLimitsAsRetryableAndHonoursRetryAfter() {
        RateLimitException limited = RateLimitException.builder()
                .headers(Headers.builder().put("retry-after", "7").build())
                .body(JsonValue.from(Map.of()))
                .build();

        AiException e = AnthropicAiGateway.classify(limited);

        assertThat(e.retryable()).isTrue();
        assertThat(e.code()).isEqualTo("ai_rate_limited");
        assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(7));
    }

    @Test
    void classifiesARejectedKeyAsPermanent() {
        UnauthorizedException rejected = UnauthorizedException.builder()
                .headers(Headers.builder().build())
                .body(JsonValue.from(Map.of()))
                .build();

        AiException e = AnthropicAiGateway.classify(rejected);

        assertThat(e.retryable()).isFalse();
        assertThat(e.code()).isEqualTo("ai_auth");
    }

    @Test
    void classifiesNetworkFailuresAsRetryable() {
        assertThat(AnthropicAiGateway.classify(new AnthropicIoException("reset", null)).retryable()).isTrue();
    }

    @Test
    void ignoresAnHttpDateRetryAfter() {
        Headers headers = Headers.builder().put("retry-after", List.of("Wed, 21 Oct 2026 07:28:00 GMT")).build();
        assertThat(AnthropicAiGateway.retryAfter(headers)).isNull();
    }
}
