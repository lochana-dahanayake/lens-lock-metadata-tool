package com.lenslock.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessage;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import com.anthropic.models.messages.TextBlockParam;
import com.lenslock.forensics.Bytes;
import com.lenslock.model.AiInsight;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Base64;
import java.util.List;

/**
 * Optional pass that looks at the picture itself. Stripping metadata does nothing about a street sign,
 * a landmark or a letter on the table, so this reports what the visible content gives away.
 * Enabled only when ANTHROPIC_API_KEY is set; the image is sent to the Claude API when the user asks.
 */
@Service
public class AiInsightService {

    private static final String SYSTEM = """
            You are a privacy auditor. The user is about to share this photo and wants to know what a stranger \
            could learn from the visible content alone, with all metadata already removed.

            Report what the pixels give away: where it was probably taken and the evidence for that (signage, \
            language, architecture, vegetation, vehicles, plates, landmarks, shop names), when, any legible text, \
            and anything in frame that exposes personal information (documents, screens, addresses, house numbers, \
            licence plates, ID cards, school or company logos, reflections).

            Be calibrated. Only narrow the location as far as the evidence supports and say so when it does not \
            support a guess. Transcribe text exactly as written. Count people but never identify anyone or guess \
            who they are from their appearance.""";

    @Value("${lenslock.ai.model:claude-opus-5-5}")
    private String model;

    /** Longest side current Claude models read without downscaling. Small signs need every pixel of it. */
    private static final int MAX_SIDE = 2576;

    private final PreviewService previews;
    private volatile AnthropicClient client;

    public boolean available() {
        return notBlank(System.getenv("ANTHROPIC_API_KEY")) || notBlank(System.getenv("ANTHROPIC_AUTH_TOKEN"));
    }

    public AiInsightService(PreviewService previews) {
        this.previews = previews;
    }

    public AiInsight inspect(String filename, byte[] bytes) throws IOException {
        if (!available()) {
            throw new IllegalStateException("AI analysis is off. Set the ANTHROPIC_API_KEY environment variable and restart the server.");
        }
        BufferedImage img = previews.render(filename, bytes, MAX_SIDE);
        if (img == null) throw new UnsupportedOperationException("This format cannot be decoded for visual analysis.");
        String base64 = Base64.getEncoder().encodeToString(Bytes.encodeJpeg(img, 0.92f));

        StructuredMessageCreateParams<AiInsight> params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(SYSTEM)
                .outputConfig(AiInsight.class)
                .addUserMessageOfContentBlockParams(List.of(
                        ContentBlockParam.ofImage(ImageBlockParam.builder()
                                .source(Base64ImageSource.builder()
                                        .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                                        .data(base64)
                                        .build())
                                .build()),
                        ContentBlockParam.ofText(TextBlockParam.builder()
                                .text("Audit this photo for what its visible content reveals.")
                                .build())))
                .build();

        StructuredMessage<AiInsight> response = client().messages().create(params);
        if (response.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
            throw new IllegalStateException("The model declined to analyse this image.");
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(text -> text.text())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("The model returned no analysis."));
    }

    private AnthropicClient client() {
        AnthropicClient c = client;
        if (c == null) {
            synchronized (this) {
                if (client == null) client = AnthropicOkHttpClient.fromEnv();
                c = client;
            }
        }
        return c;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
