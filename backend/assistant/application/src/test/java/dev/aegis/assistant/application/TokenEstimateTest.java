package dev.aegis.assistant.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aegis.assistant.application.ports.ContentPart;
import dev.aegis.assistant.application.ports.ModelMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokenEstimateTest {
    @Test
    void eachImageAddsItsProviderCostToTheEstimate() {
        ModelMessage text = ModelMessage.user("x".repeat(300));
        ModelMessage withPages = new ModelMessage(ModelMessage.Role.USER, List.of(new ContentPart.Text(
                "x".repeat(300)), new ContentPart.Image("image/jpeg", new byte[] {1}),
                new ContentPart.Image("image/jpeg", new byte[] {2})), null);

        long plain = TokenEstimate.inputTokens("system", List.of(text), List.of(), null);
        long pictured = TokenEstimate.inputTokens("system", List.of(withPages), List.of(), null);

        assertThat(pictured - plain).isEqualTo(2L * TokenEstimate.IMAGE_TOKENS);
        assertThat(withPages.withoutImages().parts()).containsExactly(new ContentPart.Text("x".repeat(300)));
    }
}
