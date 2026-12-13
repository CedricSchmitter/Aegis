package dev.aegis.assistant.application.ports;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Provider-neutral message content. Tool arguments and results are plain Java values (maps, lists, scalars). */
public sealed interface ContentPart permits ContentPart.Text, ContentPart.Image, ContentPart.ToolCall,
        ContentPart.ToolResult {

    record Text(String text) implements ContentPart {
        public Text {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * A picture for a model that can see images, for example a page preview of a scan. Gateways without vision
     * never receive one: the executor removes images before the call ({@link ModelGateway#supportsImages()}).
     */
    record Image(String mediaType, byte[] data) implements ContentPart {
        public static final Set<String> MEDIA_TYPES = Set.of("image/jpeg", "image/png");

        public Image {
            if (!MEDIA_TYPES.contains(mediaType)) {
                throw new IllegalArgumentException("unsupported image type " + mediaType);
            }
            Objects.requireNonNull(data, "data");
            if (data.length == 0) {
                throw new IllegalArgumentException("an image needs data");
            }
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        public int size() {
            return data.length;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Image image && mediaType.equals(image.mediaType)
                    && Arrays.equals(data, image.data);
        }

        @Override
        public int hashCode() {
            return 31 * mediaType.hashCode() + Arrays.hashCode(data);
        }

        @Override
        public String toString() {
            return "Image[" + mediaType + ", " + data.length + " bytes]";
        }
    }

    /** A tool call requested by the model. Its name and input are untrusted until the executor checked them. */
    record ToolCall(String id, String name, Map<String, Object> input) implements ContentPart {
        public ToolCall {
            Objects.requireNonNull(id, "id");
            name = name == null ? "" : name;
            input = input == null ? Map.of() : input;
        }
    }

    record ToolResult(String callId, String content, boolean error) implements ContentPart {
        public ToolResult {
            Objects.requireNonNull(callId, "call id");
            Objects.requireNonNull(content, "content");
        }
    }
}
