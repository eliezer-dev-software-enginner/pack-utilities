package pack.utilities.pdf;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Renders PDF documents from JSONC layout templates and arbitrary object data. */
public final class DataPdf {
    private static final Pattern EXPRESSION = Pattern.compile("\\$\\{([^}]+)}");
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .build();

    private DataPdf() {
    }

    /**
     * Writes a document from an in-memory JSONC template without external data.
     */
    public static void write(Path destination, String jsoncData) throws IOException {
        write(destination, jsoncData, Map.of());
    }

    /**
     * Writes a document from an in-memory JSONC template.
     */
    public static void write(Path destination, String jsonc, Object data) throws IOException {
        Objects.requireNonNull(jsonc, "jsonc");
        try (InputStream template = new ByteArrayInputStream(jsonc.getBytes(StandardCharsets.UTF_8))) {
            write(destination, template, data);
        }
    }

    /**
     * Writes a document without exposing PDFBox to the application.
     * The caller owns and closes {@code template}; fonts and images are loaded from the context classpath.
     */
    public static void write(Path destination, InputStream template, Object data) throws IOException {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(template, "template");
        JsonNode definition = MAPPER.readTree(template);
        JsonNode root = MAPPER.valueToTree(data);
        validate(definition);
        Path parent = destination.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        try (PDDocument document = new PDDocument();
             InputStream regularStream = resource(text(definition.path("fonts"), "regular", null));
             InputStream boldStream = resource(text(definition.path("fonts"), "bold",
                     text(definition.path("fonts"), "regular", null)))) {
            PDFont regular = PDType0Font.load(document, regularStream);
            PDFont bold = PDType0Font.load(document, boldStream);
            new Renderer(document, definition, root, regular, bold).render();
            document.save(destination.toFile());
        }
    }

    private static void validate(JsonNode definition) {
        if (!definition.path("page").isObject()) throw new IllegalArgumentException("Template PDF sem 'page'");
        if (!definition.path("fonts").isObject()) throw new IllegalArgumentException("Template PDF sem 'fonts'");
        if (!definition.path("body").isArray()) throw new IllegalArgumentException("Template PDF sem 'body'");
    }

    private static InputStream resource(String path) throws IOException {
        if (path == null || path.isBlank()) throw new IOException("Caminho de recurso PDF vazio");
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        InputStream stream = context == null ? null : context.getResourceAsStream(normalized);
        if (stream == null) stream = DataPdf.class.getResourceAsStream(path.startsWith("/") ? path : "/" + path);
        if (stream == null) throw new IOException("Recurso PDF não encontrado: " + path);
        return stream;
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : fallback;
    }

    private static final class Renderer {
        private final PDDocument document;
        private final JsonNode template;
        private final JsonNode root;
        private final PDFont regular;
        private final PDFont bold;
        private final PDRectangle pageSize;
        private final float margin;
        private PDPage page;
        private PDPageContentStream stream;
        private float y;
        private float contentX;
        private float contentWidth;
        private boolean drawingPageHeader;
        private float positionedHeaderBottom;
        private final Map<String, ElementBounds> elementBounds = new HashMap<>();
        private float renderedHeight;
        private float renderedWidth;
        private float renderedTop;

        private record ElementBounds(float x, float top, float width, float height) { }

        private Renderer(PDDocument document, JsonNode template, JsonNode root, PDFont regular, PDFont bold) {
            this.document = document;
            this.template = template;
            this.root = root;
            this.regular = regular;
            this.bold = bold;
            this.pageSize = pageSize(template.path("page"));
            this.margin = (float) template.path("page").path("margin").asDouble(42);
            this.contentX = margin;
            this.contentWidth = pageSize.getWidth() - margin * 2;
        }

        private void render() throws IOException {
            try {
                newPage();
                renderElements(template.path("body"), root);
            } finally {
                closeStream();
            }
        }

        /**
         * Resolves and draws each element in document order, recording visible bounds
         * so later elements can target its edges.
         *
         * @param elements body entries in dependency order
         * @param context data used by expressions and dynamic images
         * @throws IOException when a resource cannot be read
         */
        private void renderElements(JsonNode elements, JsonNode context) throws IOException {
            if (!elements.isArray()) return;
            for (JsonNode element : elements) {
                element = resolveAnchors(element, context);
                String type = element.path("type").asText("").toUpperCase(Locale.ROOT);
                if (!element.path("position").isObject()
                        && !"REPEAT".equals(type) && element.has("spacingBefore")) {
                    float spacing = (float) element.path("spacingBefore").asDouble();
                    if (!Float.isFinite(spacing) || spacing < 0)
                        throw new IllegalArgumentException("spacingBefore deve ser não negativo e finito");
                    space(spacing);
                }
                renderedHeight = 0;
                renderedWidth = 0;
                renderedTop = Float.NaN;
                switch (type) {
                    case "TEXT" -> drawText(element, context);
                    case "IMAGE" -> drawImage(element, context);
                    case "LINE" -> drawLine(element);
                    case "TABLE" -> drawTable(element, context);
                    case "REPEAT" -> repeat(element, context);
                    default -> throw new IllegalArgumentException("Elemento PDF desconhecido: " + type);
                }
                if (drawingPageHeader && element.path("position").isObject())
                    positionedHeaderBottom = Math.max(positionedHeaderBottom,
                            requiredPosition(element.path("position"), "y") + renderedHeight);
                String id = element.path("id").asText("");
                if (!id.isBlank() && element.path("position").isObject()
                        && ("TEXT".equals(type) || "TABLE".equals(type)
                        || "IMAGE".equals(type) || "LINE".equals(type))) {
                    if (("TABLE".equals(type) || "IMAGE".equals(type)) && renderedHeight == 0) continue;
                    if (elementBounds.containsKey(id))
                        throw new IllegalArgumentException("ID de elemento PDF duplicado: " + id);
                    JsonNode position = element.path("position");
                    float x = requiredPosition(position, "x");
                    float width = "IMAGE".equals(type) ? renderedWidth : position.has("width")
                            ? requiredPositivePosition(position, "width")
                            : pageSize.getWidth() - x;
                    elementBounds.put(id, new ElementBounds(x,
                            Float.isNaN(renderedTop) ? requiredPosition(position, "y") : renderedTop,
                            width, renderedHeight));
                }
            }
        }

        /**
         * Converts a relative position to page coordinates using earlier visible bounds.
         *
         * @param element entry whose position may contain anchors
         * @param context data used to measure variable content
         * @return entry with resolved x and y, or the unchanged absolute entry
         * @throws IOException when an anchored image cannot be decoded
         */
        private JsonNode resolveAnchors(JsonNode element, JsonNode context) throws IOException {
            JsonNode position = element.path("position");
            if (!position.isObject() || (!position.has("left") && !position.has("right")
                    && !position.has("top") && !position.has("bottom"))) return element;
            if (position.has("left") == position.has("right") || position.has("top") == position.has("bottom"))
                throw new IllegalArgumentException("Posição relativa exige uma borda horizontal e uma vertical");
            float width = requiredPositivePosition(position, "width");
            String type = element.path("type").asText("").toUpperCase(Locale.ROOT);
            if ("TABLE".equals(type) && element.path("paginate").asBoolean(false)
                    && position.has("bottom"))
                throw new IllegalArgumentException("Tabela paginada exige âncora vertical top");
            boolean fillToRight = "LINE".equals(type) && element.path("fillToRight").asBoolean(false);
            if (fillToRight && position.has("right"))
                throw new IllegalArgumentException("Linha preenchida até a borda direita exige âncora left");
            ImageSize imageSize = "IMAGE".equals(type) ? imageSize(element, context, width) : null;
            float visualWidth = imageSize == null ? width : imageSize.width();
            float x = position.has("left") ? anchor(position.path("left"), true)
                    : anchor(position.path("right"), true) - visualWidth;
            if (fillToRight) {
                width = pageSize.getWidth() - x;
                if (width <= 0) throw new IllegalArgumentException("Linha preenchida começa fora da página");
            }
            float height = position.has("bottom") ? imageSize == null
                    ? measureHeight(element, context, width) : imageSize.height() : 0;
            float top = position.has("top") ? anchor(position.path("top"), false)
                    : anchor(position.path("bottom"), false) - height;
            ObjectNode resolved = ((ObjectNode) element).deepCopy();
            ObjectNode resolvedPosition = (ObjectNode) resolved.path("position");
            resolvedPosition.put("x", x);
            resolvedPosition.put("y", top);
            if (fillToRight) resolvedPosition.put("width", width);
            return resolved;
        }

        /**
         * Measures a bottom-anchored element before its top coordinate is known.
         *
         * @param element text, table, or line to measure
         * @param context data used to size text and tables
         * @param width resolved content width in PDF points
         * @return visible height in PDF points
         * @throws IOException when text or table resources cannot be read
         */
        private float measureHeight(JsonNode element, JsonNode context, float width) throws IOException {
            String type = element.path("type").asText("").toUpperCase(Locale.ROOT);
            if ("TEXT".equals(type)) {
                float size = (float) element.path("fontSize").asDouble(10);
                float lineHeight = (float) element.path("lineHeight").asDouble(size + 3);
                PDFont font = element.path("bold").asBoolean() ? bold : regular;
                String value = interpolate(element.path("value").asText(""), context).replaceAll("[\\r\\n]+", " ");
                return wrap(value, font, size, width).size() * lineHeight;
            }
            if ("TABLE".equals(type)) {
                JsonNode columns = element.path("columns");
                JsonNode rows = resolveNode(element.path("rowsPath").asText(), context);
                if (!columns.isArray() || columns.isEmpty() || !rows.isArray()) return 0;
                float rowHeight = (float) element.path("rowHeight").asDouble(22);
                float fontSize = (float) element.path("fontSize").asDouble(9);
                float padding = (float) element.path("cellPadding").asDouble(4);
                float previousWidth = contentWidth;
                contentWidth = width;
                try {
                    float[] widths = columnWidths(columns);
                    float height = rowHeight;
                    for (JsonNode row : rows)
                        height += tableRowHeight(columns, row, widths, rowHeight, fontSize, padding);
                    return height;
                } finally { contentWidth = previousWidth; }
            }
            if ("LINE".equals(type)) return requiredPositivePosition(element, "width");
            throw new IllegalArgumentException("Âncora inferior de " + type + " ainda não é suportada");
        }

        /**
         * Measures the image drawn inside its configured box for right and bottom anchors.
         *
         * @param element image entry with a box height and optional resource path
         * @param context data used to resolve its image path
         * @param boxWidth configured box width in PDF points
         * @return visible image dimensions, or the box when the image is unavailable
         * @throws IOException when an existing image cannot be decoded
         */
        private ImageSize imageSize(JsonNode element, JsonNode context, float boxWidth) throws IOException {
            float boxHeight = requiredPositivePosition(element.path("position"), "height");
            if (!element.path("preserveRatio").asBoolean(true)) return new ImageSize(boxWidth, boxHeight);
            byte[] bytes = imageBytes(element, context);
            if (bytes == null) return new ImageSize(boxWidth, boxHeight);
            PDImageXObject source = PDImageXObject.createFromByteArray(document, bytes, "anchor-image");
            float scale = Math.min(boxWidth / source.getWidth(), boxHeight / source.getHeight());
            return new ImageSize(source.getWidth() * scale, source.getHeight() * scale);
        }

        private record ImageSize(float width, float height) { }

        private float anchor(JsonNode anchor, boolean horizontal) {
            if (!anchor.isObject()) throw new IllegalArgumentException("Âncora deve ser um objeto");
            String target = anchor.path("to").asText("");
            String edge = anchor.path("edge").asText("");
            JsonNode offsetNode = anchor.path("offset");
            if (!offsetNode.isNumber() || !Double.isFinite(offsetNode.asDouble()))
                throw new IllegalArgumentException("Âncora exige offset finito");
            float base;
            if ("page".equals(target)) {
                base = switch (edge) {
                    case "left", "top" -> 0;
                    case "right" -> horizontal ? pageSize.getWidth() : invalidAnchor(edge);
                    case "bottom" -> horizontal ? invalidAnchor(edge) : pageSize.getHeight();
                    default -> invalidAnchor(edge);
                };
            } else {
                ElementBounds bounds = elementBounds.get(target);
                if (bounds == null) throw new IllegalArgumentException("Âncora ausente ou posterior: " + target);
                base = switch (edge) {
                    case "left" -> horizontal ? bounds.x() : invalidAnchor(edge);
                    case "right" -> horizontal ? bounds.x() + bounds.width() : invalidAnchor(edge);
                    case "top" -> horizontal ? invalidAnchor(edge) : bounds.top();
                    case "bottom" -> horizontal ? invalidAnchor(edge) : bounds.top() + bounds.height();
                    default -> invalidAnchor(edge);
                };
            }
            return base + (float) offsetNode.asDouble();
        }

        private static float invalidAnchor(String edge) {
            throw new IllegalArgumentException("Borda de âncora inválida: " + edge);
        }

        private void repeat(JsonNode element, JsonNode context) throws IOException {
            JsonNode values = resolveNode(element.path("path").asText(), context);
            if (!values.isArray()) return;
            for (JsonNode value : values) renderElements(element.path("body"), value);
        }

        private void drawText(JsonNode element, JsonNode context) throws IOException {
            // position is opt-in so existing templates keep their vertical-flow semantics.
            if (element.path("position").isObject()) {
                drawAbsoluteText(element, context);
                return;
            }
            float size = (float) element.path("fontSize").asDouble(10);
            float spacing = (float) element.path("spacingAfter").asDouble(7);
            float padding = (float) element.path("padding").asDouble(0);
            if (!Float.isFinite(padding) || padding < 0) throw new IllegalArgumentException("TEXT.padding deve ser não negativo");
            PDFont font = element.path("bold").asBoolean() ? bold : regular;
            String value = interpolate(element.path("value").asText(""), context).replaceAll("[\\r\\n]+", " ");
            float availableWidth = Math.max(1, writableWidth() - 2 * padding);
            List<String> lines = wrap(value, font, size, availableWidth);
            ensure(lines.size() * (size + 3) + spacing);
            for (String line : lines) {
                float width = width(line, font, size);
                float x = switch (element.path("align").asText("LEFT").toUpperCase(Locale.ROOT)) {
                    case "CENTER" -> contentX + padding + Math.max(0, (availableWidth - width) / 2);
                    case "RIGHT" -> contentX + padding + Math.max(0, availableWidth - width);
                    default -> contentX + padding;
                };
                setNonStrokingColor(element, "color", 0, 0, 0);
                stream.beginText();
                stream.setFont(font, size);
                stream.newLineAtOffset(x, y);
                stream.showText(line);
                stream.endText();
                stream.setNonStrokingColor(0, 0, 0);
                y -= size + 3;
            }
            y -= spacing;
        }

        private void drawAbsoluteText(JsonNode element, JsonNode context) throws IOException {
            JsonNode position = element.path("position");
            // Visual editors use a top-left origin; values remain in PDF points, not screen pixels.
            float x = requiredPosition(position, "x");
            float top = requiredPosition(position, "y");
            float availableWidth = position.has("width")
                    ? requiredPositivePosition(position, "width")
                    : page.getMediaBox().getWidth() - x;
            if (x < 0 || top < 0 || x + availableWidth > page.getMediaBox().getWidth()) {
                throw new IllegalArgumentException("Posição absoluta de TEXT fora da largura ou do topo da página");
            }

            float size = (float) element.path("fontSize").asDouble(10);
            float lineHeight = (float) element.path("lineHeight").asDouble(size + 3);
            if (size <= 0 || lineHeight <= 0) {
                throw new IllegalArgumentException("TEXT absoluto exige fontSize e lineHeight positivos");
            }
            PDFont font = element.path("bold").asBoolean() ? bold : regular;
            String value = interpolate(element.path("value").asText(""), context).replaceAll("[\\r\\n]+", " ");
            List<String> lines = wrap(value, font, size, availableWidth);
            renderedHeight = lines.size() * lineHeight;
            // PDFBox positions text by its baseline from the bottom-left, so convert the
            // editor's top edge using the embedded font ascent.
            float ascent = font.getFontDescriptor().getAscent() / 1000f * size;
            float baseline = page.getMediaBox().getHeight() - top - ascent;
            float lastBaseline = baseline - lineHeight * Math.max(0, lines.size() - 1);
            if (lastBaseline < 0) {
                throw new IllegalArgumentException("TEXT absoluto ultrapassa a base da página");
            }

            // Absolute elements deliberately do not mutate the flow cursor (y).
            setNonStrokingColor(element, "color", 0, 0, 0);
            for (int index = 0; index < lines.size(); index++) {
                String line = lines.get(index);
                float lineWidth = width(line, font, size);
                float lineX = switch (element.path("align").asText("LEFT").toUpperCase(Locale.ROOT)) {
                    case "CENTER" -> x + Math.max(0, (availableWidth - lineWidth) / 2);
                    case "RIGHT" -> x + Math.max(0, availableWidth - lineWidth);
                    default -> x;
                };
                stream.beginText();
                stream.setFont(font, size);
                stream.newLineAtOffset(lineX, baseline - index * lineHeight);
                stream.showText(line);
                stream.endText();
            }
            stream.setNonStrokingColor(0, 0, 0);
        }

        private static float requiredPosition(JsonNode position, String field) {
            JsonNode value = position.path(field);
            if (!value.isNumber() || !Double.isFinite(value.asDouble())) {
                throw new IllegalArgumentException("position." + field + " deve ser um número finito");
            }
            return (float) value.asDouble();
        }

        private static float requiredPositivePosition(JsonNode position, String field) {
            float value = requiredPosition(position, field);
            if (value <= 0) throw new IllegalArgumentException("position." + field + " deve ser positivo");
            return value;
        }

        /**
         * Carrega e desenha uma imagem no modo absoluto ou no fluxo vertical legado.
         * A presença de {@code position} ativa coordenadas com origem no canto superior
         * esquerdo, sem alterar o cursor usado pelos demais elementos do fluxo.
         */
        private void drawImage(JsonNode element, JsonNode context) throws IOException {
            byte[] bytes = imageBytes(element, context);
            if (bytes == null) return;
            PDImageXObject image = PDImageXObject.createFromByteArray(document, bytes, "data-pdf-image");
            if (element.path("position").isObject()) {
                drawAbsoluteImage(element.path("position"), image,
                        element.path("preserveRatio").asBoolean(true));
                return;
            }

            drawFlowImage(element, image);
        }

        /**
         * Resolve primeiro um arquivo informado por {@code path} e, quando ele não
         * existe, tenta {@code fallbackResource} no classpath da aplicação.
         */
        private byte[] imageBytes(JsonNode element, JsonNode context) throws IOException {
            String path = interpolate(element.path("path").asText(""), context).trim();
            byte[] bytes = null;
            if (!path.isBlank()) {
                Path file = Path.of(path);
                if (Files.isRegularFile(file)) bytes = Files.readAllBytes(file);
            }
            if (bytes == null) {
                String fallback = element.path("fallbackResource").asText("");
                if (!fallback.isBlank()) try (InputStream input = resource(fallback)) { bytes = input.readAllBytes(); }
            }
            return bytes;
        }

        /**
         * Desenha uma imagem usando o contrato histórico de tamanho máximo,
         * alinhamento e avanço do cursor vertical.
         */
        private void drawFlowImage(JsonNode element, PDImageXObject image) throws IOException {
            float maxWidth = (float) element.path("maxWidth").asDouble(120);
            float maxHeight = (float) element.path("maxHeight").asDouble(60);
            float scale = Math.min(maxWidth / image.getWidth(), maxHeight / image.getHeight());
            float width = image.getWidth() * scale;
            float height = image.getHeight() * scale;
            ensure(height + element.path("spacingAfter").asDouble(8));
            float x = switch (element.path("align").asText("LEFT").toUpperCase(Locale.ROOT)) {
                case "CENTER" -> contentX + (writableWidth() - width) / 2;
                case "RIGHT" -> contentX + writableWidth() - width;
                default -> contentX;
            };
            stream.drawImage(image, x, y - height, width, height);
            y -= height + (float) element.path("spacingAfter").asDouble(8);
        }

        /**
         * Desenha uma imagem nas dimensões exatas declaradas em pontos PDF.
         * Por exemplo, {@code x=40, y=60, width=100, height=80} ocupa o retângulo
         * iniciado 40 pontos à direita e 60 pontos abaixo do topo da página.
         */
        private void drawAbsoluteImage(JsonNode position, PDImageXObject image,
                                       boolean preserveRatio) throws IOException {
            float x = requiredPosition(position, "x");
            float top = requiredPosition(position, "y");
            float width = requiredPositivePosition(position, "width");
            float height = requiredPositivePosition(position, "height");
            float pageWidth = page.getMediaBox().getWidth();
            float pageHeight = page.getMediaBox().getHeight();
            renderedWidth = width;
            renderedHeight = height;
            if (preserveRatio) {
                // A imagem cabe na caixa sem deformar: 20x10 em uma caixa 80x80 vira 80x40.
                float scale = Math.min(width / image.getWidth(), height / image.getHeight());
                renderedWidth = image.getWidth() * scale;
                renderedHeight = image.getHeight() * scale;
            }
            if (x < 0 || top < 0 || x + renderedWidth > pageWidth || top + renderedHeight > pageHeight)
                throw new IllegalArgumentException("Posição absoluta de IMAGE fora da página");
            // ImageView mantém o conteúdo no canto superior esquerdo quando a
            // proporção reduz a área útil; o PDF repete essa mesma âncora para
            // que x/y tenham a mesma leitura no canvas e no documento final.
            // O editor mede y a partir do topo; o PDFBox mede a partir da base.
            float pdfY = pageHeight - top - renderedHeight;
            stream.drawImage(image, x, pdfY, renderedWidth, renderedHeight);
        }

        /**
         * Desenha uma linha na posição absoluta solicitada ou preserva o modo
         * histórico de régua no fluxo vertical quando {@code position} não existe.
         */
        private void drawLine(JsonNode element) throws IOException {
            if (element.path("position").isObject()) {
                drawAbsoluteLine(element);
                return;
            }

            ensure(8);
            stream.setLineWidth((float) element.path("width").asDouble(.5));
            setStrokingColor(element, "color", 0, 0, 0);
            stream.moveTo(contentX, y);
            stream.lineTo(contentX + writableWidth(), y);
            stream.stroke();
            stream.setStrokingColor(0, 0, 0);
            y -= (float) element.path("spacingAfter").asDouble(8);
        }

        /**
         * Desenha uma linha com origem superior esquerda sem alterar o cursor do
         * fluxo. {@code position.width} é o comprimento, enquanto o {@code width}
         * do elemento continua representando a espessura do traço.
         */
        private void drawAbsoluteLine(JsonNode element) throws IOException {
            JsonNode position = element.path("position");
            float x = requiredPosition(position, "x");
            float top = requiredPosition(position, "y");
            float length = requiredPositivePosition(position, "width");
            float strokeWidth = (float) element.path("width").asDouble(.5);
            float pageWidth = page.getMediaBox().getWidth();
            float pageHeight = page.getMediaBox().getHeight();
            if (!Float.isFinite(strokeWidth) || strokeWidth <= 0) {
                throw new IllegalArgumentException("LINE absoluta exige width positivo");
            }
            if (x < 0 || top < 0 || x + length > pageWidth || top + strokeWidth > pageHeight) {
                throw new IllegalArgumentException("Posição absoluta de LINE fora da página");
            }

            // O traço fica centralizado no retângulo visual iniciado em top.
            // Exemplo: top=200 e espessura=4 desenham entre y=200 e y=204.
            float pdfY = pageHeight - top - strokeWidth / 2;
            stream.setLineWidth(strokeWidth);
            setStrokingColor(element, "color", 0, 0, 0);
            stream.moveTo(x, pdfY);
            stream.lineTo(x + length, pdfY);
            stream.stroke();
            renderedHeight = strokeWidth;
            stream.setStrokingColor(0, 0, 0);
        }

        private void drawTable(JsonNode element, JsonNode context) throws IOException {
            JsonNode columns = element.path("columns");
            JsonNode rows = resolveNode(element.path("rowsPath").asText(), context);
            if (!columns.isArray() || columns.isEmpty() || !rows.isArray()) return;
            if (element.path("position").isObject()) {
                drawAbsoluteTable(element, context, columns, rows);
                return;
            }
            float rowHeight = (float) element.path("rowHeight").asDouble(22);
            float fontSize = (float) element.path("fontSize").asDouble(9);
            float headerFontSize = (float) element.path("headerFontSize").asDouble(fontSize);
            float padding = (float) element.path("cellPadding").asDouble(4);
            float[] widths = columnWidths(columns);
            ensure(rowHeight * 2);
            drawTableRow(element, columns, context, widths, rowHeight, headerFontSize, padding, true, false);
            int rowIndex = 0;
            for (JsonNode row : rows) {
                float actualHeight = tableRowHeight(columns, row, widths, rowHeight, fontSize, padding);
                if (y - actualHeight < margin) {
                    newPage();
                    drawTableRow(element, columns, context, widths, rowHeight, headerFontSize, padding, true, false);
                }
                drawTableRow(element, columns, row, widths, actualHeight, fontSize, padding, false, rowIndex++ % 2 == 1);
            }
            y -= (float) element.path("spacingAfter").asDouble(0);
        }

        /**
         * Draws a positioned table, delegating to pagination when requested.
         *
         * @param element table definition with an absolute or resolved position
         * @param context data context used by interpolated cells
         * @param columns table column definitions
         * @param rows resolved data rows
         */
        private void drawAbsoluteTable(JsonNode element, JsonNode context, JsonNode columns,
                                       JsonNode rows) throws IOException {
            JsonNode position = element.path("position");
            float x = requiredPosition(position, "x");
            float top = requiredPosition(position, "y");
            float width = requiredPositivePosition(position, "width");
            float rowHeight = (float) element.path("rowHeight").asDouble(22);
            float fontSize = (float) element.path("fontSize").asDouble(9);
            float headerFontSize = (float) element.path("headerFontSize").asDouble(fontSize);
            float padding = (float) element.path("cellPadding").asDouble(4);
            if (element.path("paginate").asBoolean(false)) {
                drawPaginatedAbsoluteTable(element, context, columns, rows, x, top, width,
                        rowHeight, fontSize, headerFontSize, padding);
                return;
            }
            float[] widths;
            float tableHeight = rowHeight;
            float measurementWidth = contentWidth;
            contentWidth = width;
            try {
                widths = columnWidths(columns);
                for (JsonNode row : rows)
                    tableHeight += tableRowHeight(columns, row, widths, rowHeight, fontSize, padding);
            } finally {
                contentWidth = measurementWidth;
            }
            if (rowHeight <= 0 || fontSize <= 0 || headerFontSize <= 0 || padding < 0
                    || x < 0 || top < 0 || x + width > pageSize.getWidth()
                    || top + tableHeight > pageSize.getHeight()) {
                throw new IllegalArgumentException("Posição ou dimensões absolutas de TABLE fora da página");
            }
            renderedHeight = tableHeight;
            float previousX = contentX;
            float previousWidth = contentWidth;
            float previousY = y;
            try {
                contentX = x;
                contentWidth = width;
                y = pageSize.getHeight() - top;
                drawTableRow(element, columns, context, widths, rowHeight, headerFontSize, padding, true, false);
                int rowIndex = 0;
                for (JsonNode row : rows) {
                    float actualHeight = tableRowHeight(columns, row, widths, rowHeight, fontSize, padding);
                    drawTableRow(element, columns, row, widths, actualHeight, fontSize, padding,
                            false, rowIndex++ % 2 == 1);
                }
            } finally {
                contentX = previousX;
                contentWidth = previousWidth;
                y = previousY;
            }
        }

        /**
         * Continues an editor-positioned table on later pages and records its final-page
         * bounds so an element anchored below it follows the last rendered row.
         *
         * @param table positioned table definition
         * @param context data context used by the table header
         * @param columns column definitions
         * @param rows resolved data rows
         * @param x left position in PDF points
         * @param top first-page top position in PDF points
         * @param width table width in PDF points
         * @param rowHeight minimum row and header height
         * @param fontSize data-cell font size
         * @param headerFontSize header font size
         * @param padding horizontal cell padding
         */
        private void drawPaginatedAbsoluteTable(JsonNode table, JsonNode context, JsonNode columns,
                                                JsonNode rows, float x, float top, float width,
                                                float rowHeight, float fontSize, float headerFontSize,
                                                float padding) throws IOException {
            if (!Float.isFinite(rowHeight) || !Float.isFinite(fontSize)
                    || !Float.isFinite(headerFontSize) || !Float.isFinite(padding)
                    || rowHeight <= 0 || fontSize <= 0 || headerFontSize <= 0 || padding < 0
                    || x < 0 || top < 0 || x + width > pageSize.getWidth()
                    || top + rowHeight * 2 > pageSize.getHeight() - margin)
                throw new IllegalArgumentException("Posição ou dimensões da tabela paginada fora da página");
            float previousX = contentX;
            float previousWidth = contentWidth;
            float previousY = y;
            boolean continued = false;
            try {
                contentX = x;
                contentWidth = width;
                float[] widths = columnWidths(columns);
                y = pageSize.getHeight() - top;
                float segmentStartY = y;
                if (rows.size() > 0 && y - rowHeight
                        - tableRowHeight(columns, rows.get(0), widths, rowHeight, fontSize, padding) < margin)
                    throw new IllegalArgumentException("Tabela paginada começa sem espaço para a primeira linha");
                drawTableRow(table, columns, context, widths, rowHeight, headerFontSize, padding, true, false);
                int rowIndex = 0;
                for (JsonNode row : rows) {
                    float actualHeight = tableRowHeight(columns, row, widths, rowHeight, fontSize, padding);
                    if (actualHeight + rowHeight > pageSize.getHeight() - margin * 2)
                        throw new IllegalArgumentException("Linha da tabela paginada maior que a página");
                    if (y - actualHeight < margin) {
                        newPage();
                        continued = true;
                        contentX = x;
                        contentWidth = width;
                        segmentStartY = y;
                        if (y - rowHeight - actualHeight < margin)
                            throw new IllegalArgumentException("Linha da tabela paginada não cabe após o cabeçalho");
                        drawTableRow(table, columns, context, widths, rowHeight, headerFontSize, padding, true, false);
                    }
                    drawTableRow(table, columns, row, widths, actualHeight, fontSize, padding,
                            false, rowIndex++ % 2 == 1);
                }
                renderedTop = pageSize.getHeight() - segmentStartY;
                renderedHeight = segmentStartY - y;
                renderedWidth = width;
            } finally {
                contentX = previousX;
                contentWidth = previousWidth;
                if (!continued) y = Math.min(previousY, y);
            }
        }

        private void drawTableRow(JsonNode table, JsonNode columns, JsonNode row, float[] widths, float height,
                                  float fontSize, float padding, boolean header, boolean alternate) throws IOException {
            float x = contentX;
            float bottom = y - height;
            if (header) {
                setNonStrokingColor(table, "headerBackgroundColor", 238, 238, 238);
                stream.addRect(x, bottom, writableWidth(), height);
                stream.fill();
            } else if (alternate && table.has("alternateRowColor")) {
                setNonStrokingColor(table, "alternateRowColor", 255, 255, 255);
                stream.addRect(x, bottom, writableWidth(), height);
                stream.fill();
            }
            for (int index = 0; index < columns.size(); index++) {
                JsonNode column = columns.get(index);
                if (table.path("showBorders").asBoolean(true)) {
                    setStrokingColor(table, "borderColor", 0, 0, 0);
                    stream.setLineWidth((float) table.path("borderWidth").asDouble(.5));
                    stream.addRect(x, bottom, widths[index], height);
                    stream.stroke();
                }
                String templateValue = header ? column.path("header").asText("")
                        : column.path("value").asText("");
                String value = interpolate(templateValue, row);
                PDFont font = header ? bold : regular;
                List<String> lines = !header && column.path("wrap").asBoolean(false)
                        ? wrap(value, font, fontSize, widths[index] - padding * 2)
                        : List.of(fit(value, font, fontSize, widths[index] - padding * 2));
                String align = column.path("align").asText("LEFT").toUpperCase(Locale.ROOT);
                setNonStrokingColor(table, header ? "headerTextColor" : "textColor", 0, 0, 0);
                float lineHeight = fontSize + 3;
                for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
                    String line = lines.get(lineIndex);
                    float textWidth = width(line, font, fontSize);
                    float textX = switch (align) {
                        case "CENTER" -> x + (widths[index] - textWidth) / 2;
                        case "RIGHT" -> x + widths[index] - padding - textWidth;
                        default -> x + padding;
                    };
                    stream.beginText();
                    stream.setFont(font, fontSize);
                    stream.newLineAtOffset(textX, bottom + (height - lines.size() * lineHeight) / 2
                            + (lines.size() - lineIndex) * lineHeight - fontSize);
                    stream.showText(line);
                    stream.endText();
                }
                x += widths[index];
            }
            stream.setNonStrokingColor(0, 0, 0);
            stream.setStrokingColor(0, 0, 0);
            y = bottom;
        }

        /** Returns enough height for every opted-in wrapped cell, preserving the table's minimum row height. */
        private float tableRowHeight(JsonNode columns, JsonNode row, float[] widths, float minimum,
                                     float fontSize, float padding) throws IOException {
            float height = minimum;
            for (int index = 0; index < columns.size(); index++) {
                JsonNode column = columns.get(index);
                if (!column.path("wrap").asBoolean(false)) continue;
                String value = interpolate(column.path("value").asText(""), row);
                int lines = wrap(value, regular, fontSize, widths[index] - padding * 2).size();
                height = Math.max(height, lines * (fontSize + 3) + padding * 2);
            }
            return height;
        }

        private float[] columnWidths(JsonNode columns) {
            float total = 0;
            for (JsonNode column : columns) total += column.path("weight").asDouble(1);
            float[] widths = new float[columns.size()];
            for (int index = 0; index < columns.size(); index++) {
                widths[index] = writableWidth() * (float) (columns.get(index).path("weight").asDouble(1) / total);
            }
            return widths;
        }

        private void space(float height) throws IOException {
            ensure(height);
            y -= height;
        }

        private void ensure(double height) throws IOException {
            if (!drawingPageHeader && y - height < margin) newPage();
        }

        private void newPage() throws IOException {
            closeStream();
            // Positioned IDs describe bounds on one page. A repeated header may reuse
            // the same IDs on every page, while cross-page anchors remain unsupported.
            elementBounds.clear();
            page = new PDPage(pageSize);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            contentX = margin;
            contentWidth = page.getMediaBox().getWidth() - margin * 2;
            y = page.getMediaBox().getHeight() - margin;
            positionedHeaderBottom = 0;
            JsonNode header = template.path("pageHeader");
            if (header.isArray()) {
                drawingPageHeader = true;
                try { renderElements(header, root); }
                finally { drawingPageHeader = false; }
                if (positionedHeaderBottom > 0)
                    y = Math.min(y, page.getMediaBox().getHeight() - positionedHeaderBottom - 8);
            }
        }

        private String interpolate(String value, JsonNode context) {
            Matcher matcher = EXPRESSION.matcher(value);
            StringBuilder result = new StringBuilder();
            while (matcher.find()) {
                JsonNode node = resolveNode(matcher.group(1).trim(), context);
                matcher.appendReplacement(result, Matcher.quoteReplacement(node.isValueNode() ? node.asText() : ""));
            }
            matcher.appendTail(result);
            return result.toString();
        }

        private JsonNode resolveNode(String path, JsonNode context) {
            if (path == null || path.isBlank() || ".".equals(path)) return context;
            JsonNode local = descend(context, path);
            return local.isMissingNode() ? descend(root, path) : local;
        }

        private JsonNode descend(JsonNode source, String path) {
            JsonNode current = source;
            for (String part : path.split("\\.")) {
                if (part.isBlank()) continue;
                current = current.path(part);
                if (current.isMissingNode()) return current;
            }
            return current;
        }

        private List<String> wrap(String text, PDFont font, float size, float available) throws IOException {
            if (text == null || text.isBlank()) return List.of("");
            List<String> result = new ArrayList<>();
            String remaining = text.trim().replaceAll("\\s+", " ");
            while (!remaining.isBlank()) {
                int cut = remaining.length();
                while (cut > 1 && width(remaining.substring(0, cut), font, size) > available) {
                    int space = remaining.lastIndexOf(' ', cut - 1);
                    cut = space > 0 ? space : cut - 1;
                }
                result.add(remaining.substring(0, cut).trim());
                remaining = remaining.substring(cut).trim();
            }
            return result;
        }

        private String fit(String value, PDFont font, float size, float available) throws IOException {
            String clean = Objects.toString(value, "").replaceAll("[\\r\\n]+", " ");
            if (width(clean, font, size) <= available) return clean;
            String suffix = "…";
            while (!clean.isEmpty() && width(clean + suffix, font, size) > available) {
                clean = clean.substring(0, clean.length() - 1);
            }
            return clean + suffix;
        }

        private float width(String value, PDFont font, float size) throws IOException {
            return font.getStringWidth(value) / 1000f * size;
        }

        private float writableWidth() {
            return contentWidth;
        }

        private void setNonStrokingColor(JsonNode element, String field, int red, int green, int blue)
                throws IOException {
            int[] color = color(element.path(field).asText(""), red, green, blue);
            stream.setNonStrokingColor(color[0], color[1], color[2]);
        }

        private void setStrokingColor(JsonNode element, String field, int red, int green, int blue)
                throws IOException {
            int[] color = color(element.path(field).asText(""), red, green, blue);
            stream.setStrokingColor(color[0], color[1], color[2]);
        }

        /**
         * Converte cores CSS hexadecimais para RGB do PDF. As formas abreviadas
         * {@code #RGB} e {@code #RGBA} repetem cada nibble; o canal alfa é
         * ignorado porque o traço PDF usa apenas cor opaca.
         *
         * @param value cor textual recebida no JSONC
         * @param red fallback do canal vermelho
         * @param green fallback do canal verde
         * @param blue fallback do canal azul
         * @return canais RGB prontos para o PDFBox
         */
        private static int[] color(String value, int red, int green, int blue) {
            String hex = Objects.toString(value, "").trim();
            if (hex.startsWith("#")) hex = hex.substring(1);
            if (hex.matches("(?i)[0-9a-f]{3,4}")) {
                return new int[]{Integer.parseInt(hex.substring(0, 1) + hex.substring(0, 1), 16),
                        Integer.parseInt(hex.substring(1, 2) + hex.substring(1, 2), 16),
                        Integer.parseInt(hex.substring(2, 3) + hex.substring(2, 3), 16)};
            }
            // #RRGGBBAA segue a mesma convenção CSS; o PDFBox recebe só RGB.
            if (hex.matches("(?i)[0-9a-f]{8}")) hex = hex.substring(0, 6);
            if (hex.matches("(?i)[0-9a-f]{6}")) return new int[]{
                    Integer.parseInt(hex.substring(0, 2), 16),
                    Integer.parseInt(hex.substring(2, 4), 16),
                    Integer.parseInt(hex.substring(4, 6), 16)};
            return new int[]{red, green, blue};
        }

        private void closeStream() throws IOException {
            if (stream != null) {
                stream.close();
                stream = null;
            }
        }

        private static PDRectangle pageSize(JsonNode page) {
            PDRectangle size = switch (page.path("size").asText("A4").toUpperCase(Locale.ROOT)) {
                case "A3" -> PDRectangle.A3;
                case "LETTER" -> PDRectangle.LETTER;
                default -> PDRectangle.A4;
            };
            return "LANDSCAPE".equalsIgnoreCase(page.path("orientation").asText())
                    ? new PDRectangle(size.getHeight(), size.getWidth()) : size;
        }
    }
}
