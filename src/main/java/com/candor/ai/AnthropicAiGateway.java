package com.candor.ai;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.Headers;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.BadRequestException;
import com.anthropic.errors.InternalServerException;
import com.anthropic.errors.NotFoundException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import com.anthropic.models.messages.StructuredOutputConfig;
import com.anthropic.models.messages.StructuredTextBlock;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.Usage;
import com.candor.config.CandorProperties;
import com.candor.matching.MatchDraft;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * {@link AiGateway} backed by Claude, through the official Anthropic Java SDK.
 *
 * <ul>
 *   <li><b>Structured outputs.</b> Each call passes a Java record as the output
 *       schema; the API constrains the reply to it and the SDK parses it into
 *       that record. No "please reply with JSON" and no re-asking on bad JSON.</li>
 *   <li><b>Prompt caching.</b> The CV goes first in the user message with a cache
 *       breakpoint: analysing several jobs against the same CV re-reads it from
 *       the cache at a fraction of the price.</li>
 *   <li><b>Refusal fallback.</b> If a safety classifier declines a request, the
 *       API re-runs it on a fallback model server-side ({@code fallbacks: "default"}).</li>
 *   <li><b>Error classification.</b> Every SDK failure is mapped to a retryable or
 *       a permanent {@link AiException}; the task queue decides what to do with it.</li>
 * </ul>
 */
@Component
public class AnthropicAiGateway implements AiGateway {

    private static final Logger log = LoggerFactory.getLogger(AnthropicAiGateway.class);
    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private static final long EXTRACT_MAX_TOKENS = 4_000;
    private static final long LETTER_MAX_TOKENS = 8_000;

    private final CandorProperties.Ai settings;
    private final Prompts prompts;
    private final MeterRegistry meters;
    private final AnthropicClient client;

    public AnthropicAiGateway(CandorProperties properties, Prompts prompts, MeterRegistry meters) {
        this.settings = properties.ai();
        this.prompts = prompts;
        this.meters = meters;
        this.client = settings.configured() ? buildClient(settings) : null;
        if (client == null) {
            log.warn("CANDOR_AI_API_KEY is not set: the board works, but AI features are disabled.");
        }
    }

    private static AnthropicClient buildClient(CandorProperties.Ai settings) {
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder()
                .apiKey(settings.apiKey())
                .maxRetries(settings.sdkMaxRetries())
                .timeout(settings.timeout());
        if (settings.baseUrl() != null && !settings.baseUrl().isBlank()) {
            builder.baseUrl(settings.baseUrl());
        }
        return builder.build();
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }

    @Override
    public boolean isConfigured() {
        return client != null;
    }

    @Override
    public AiResponse<JobAdDetails> extractJobDetails(String jobAdText) {
        List<ContentBlockParam> content = List.of(text("=== JOB ADVERTISEMENT ===\n" + jobAdText, false));
        return call("extract_job", prompts.extractJobSystem(), content, JobAdDetails.class,
                EXTRACT_MAX_TOKENS, OutputConfig.Effort.LOW);
    }

    @Override
    public AiResponse<MatchDraft> analyzeMatch(MatchRequest request) {
        List<ContentBlockParam> content = List.of(
                text("=== CANDIDATE CV ===\n" + request.cvText(), true),
                text(jobHeader("JOB", request.role(), request.company())
                        + "\n\n=== JOB ADVERTISEMENT ===\n" + request.jobAdText(), false));
        return call("analyze_match", prompts.analyzeMatchSystem(request.language()), content, MatchDraft.class,
                settings.maxTokens(), effort());
    }

    @Override
    public AiResponse<CoverLetterDraft> writeCoverLetter(CoverLetterRequest request) {
        CoverLetterOptions options = request.options().normalized();
        StringBuilder rest = new StringBuilder()
                .append(jobHeader("ROLE", request.role(), request.company()))
                .append("\n\n=== JOB ADVERTISEMENT ===\n").append(request.jobAdText());
        if (!request.verifiedMatches().isEmpty()) {
            rest.append("\n\n=== VERIFIED MATCHES (strongest selling points) ===\n");
            request.verifiedMatches().forEach(m -> rest.append("- ").append(m).append('\n'));
        }
        rest.append("\n\n=== CANDIDATE'S NOTES ===\n").append(options.notes().isEmpty() ? "(none)" : options.notes());

        List<ContentBlockParam> content = List.of(
                text("=== CANDIDATE CV ===\n" + request.cvText(), true),
                text(rest.toString(), false));
        AiResponse<CoverLetterDraft> response = call("cover_letter", prompts.coverLetterSystem(options), content,
                CoverLetterDraft.class, LETTER_MAX_TOKENS, effort());
        if (response.value().letter() == null || response.value().letter().isBlank()) {
            throw AiException.retryable("ai_empty", "The AI returned an empty letter. Retrying.", null, null);
        }
        return response;
    }

    private <T> AiResponse<T> call(String operation, String system, List<ContentBlockParam> content,
                                   Class<T> outputType, long maxTokens, OutputConfig.Effort effort) {
        if (client == null) {
            throw AiException.permanent("ai_not_configured", "AI features are not configured on this server.", null);
        }

        StructuredMessageCreateParams.Builder<T> params = MessageCreateParams.builder()
                .model(settings.model())
                .maxTokens(maxTokens)
                .systemOfTextBlockParams(List.of(TextBlockParam.builder().text(system).build()))
                .addUserMessageOfBlockParams(content)
                .outputConfig(outputType);
        params.outputConfig(StructuredOutputConfig.<T>builder().format(outputType).effort(effort).build());
        if (settings.fallbacksEnabled()) {
            params.putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
                    .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        }

        Timer.Sample sample = Timer.start(meters);
        String outcome = "error";
        try {
            StructuredMessage<T> message = client.messages().create(params.build());
            StopReason stop = message.stopReason().orElse(null);
            if (StopReason.REFUSAL.equals(stop)) {
                throw AiException.permanent("ai_refused",
                        "The AI declined to process this request. Check the job ad and CV text for anything unusual, then try again.",
                        null);
            }
            if (StopReason.MAX_TOKENS.equals(stop)) {
                throw AiException.permanent("ai_truncated",
                        "The AI response was cut off before it finished. Try again, or shorten the job ad.", null);
            }
            T value = message.content().stream()
                    .flatMap(block -> block.text().stream())
                    .map(StructuredTextBlock::text)
                    .findFirst()
                    .orElseThrow(() -> AiException.retryable("ai_empty", "The AI returned an empty reply. Retrying.",
                            null, null));

            Usage usage = message.usage();
            String model = message.model().asString();
            recordUsage(operation, model, usage);
            outcome = "success";
            return new AiResponse<>(value, new AiUsage(model, usage.inputTokens(), usage.outputTokens()));
        } catch (AiException e) {
            outcome = e.code();
            throw e;
        } catch (AnthropicException e) {
            AiException mapped = classify(e);
            outcome = mapped.code();
            throw mapped;
        } finally {
            sample.stop(meters.timer("candor.ai.call", "operation", operation, "outcome", outcome));
        }
    }

    /** Most specific first: what can be retried later, and what never will succeed. */
    static AiException classify(AnthropicException e) {
        if (e instanceof RateLimitException rateLimited) {
            return AiException.retryable("ai_rate_limited",
                    "The AI service is busy. Your request will be retried automatically.",
                    retryAfter(rateLimited.headers()), e);
        }
        if (e instanceof UnauthorizedException || e instanceof PermissionDeniedException) {
            log.error("The Anthropic API rejected the configured credentials: {}", e.getMessage());
            return AiException.permanent("ai_auth",
                    "The server's AI credentials were rejected. Ask the administrator to check the API key.", e);
        }
        if (e instanceof NotFoundException) {
            log.error("The configured model is not available: {}", e.getMessage());
            return AiException.permanent("ai_model_unavailable", "The configured AI model is not available.", e);
        }
        if (e instanceof BadRequestException badRequest) {
            log.error("The Anthropic API rejected the request: {}", badRequest.body());
            return AiException.permanent("ai_bad_request", "The AI service could not process this request.", e);
        }
        if (e instanceof InternalServerException) {
            return AiException.retryable("ai_unavailable", "The AI service had a temporary problem. Retrying.", null, e);
        }
        if (e instanceof AnthropicServiceException service) {
            int status = service.statusCode();
            if (status == 529 || status == 408 || status >= 500) {
                return AiException.retryable("ai_overloaded", "The AI service is overloaded. Retrying.",
                        retryAfter(service.headers()), e);
            }
            if (status == 413) {
                return AiException.permanent("ai_too_large",
                        "The CV and job ad together are too long for the AI. Shorten one of them.", e);
            }
            log.error("Unexpected Anthropic API status {}: {}", status, e.getMessage());
            return AiException.permanent("ai_error", "The AI service returned an error.", e);
        }
        if (e instanceof AnthropicIoException) {
            return AiException.retryable("ai_unreachable", "Could not reach the AI service. Retrying.", null, e);
        }
        if (e instanceof AnthropicInvalidDataException) {
            return AiException.retryable("ai_invalid_response", "The AI reply could not be read. Retrying.", null, e);
        }
        return AiException.retryable("ai_error", "The AI request failed. Retrying.", null, e);
    }

    static Duration retryAfter(Headers headers) {
        if (headers == null) {
            return null;
        }
        List<String> values = new ArrayList<>(headers.values("retry-after"));
        if (values.isEmpty()) {
            return null;
        }
        try {
            double seconds = Double.parseDouble(values.getFirst().strip());
            return seconds > 0 ? Duration.ofMillis((long) (seconds * 1000)) : null;
        } catch (NumberFormatException notSeconds) {
            return null; // an HTTP-date; the queue's own back-off applies
        }
    }

    private void recordUsage(String operation, String model, Usage usage) {
        meters.counter("candor.ai.tokens", "operation", operation, "kind", "input").increment(usage.inputTokens());
        meters.counter("candor.ai.tokens", "operation", operation, "kind", "output").increment(usage.outputTokens());
        long cacheRead = usage.cacheReadInputTokens().orElse(0L);
        meters.counter("candor.ai.tokens", "operation", operation, "kind", "cache_read").increment(cacheRead);
        log.info("AI {} done: model={}, input={}, output={}, cacheRead={}", operation, model,
                usage.inputTokens(), usage.outputTokens(), cacheRead);
    }

    private OutputConfig.Effort effort() {
        return OutputConfig.Effort.of(settings.effort().toLowerCase(Locale.ROOT));
    }

    private static String jobHeader(String label, String role, String company) {
        String r = role == null || role.isBlank() ? "the advertised position" : role;
        return label + ": " + r + (company == null || company.isBlank() ? "" : " at " + company);
    }

    private static ContentBlockParam text(String text, boolean cacheBreakpoint) {
        TextBlockParam.Builder block = TextBlockParam.builder().text(text);
        if (cacheBreakpoint) {
            block.cacheControl(CacheControlEphemeral.builder().build());
        }
        return ContentBlockParam.ofText(block.build());
    }
}
