package pack.utilities.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DataPdfTest {
    @TempDir Path directory;

    /** Confirms that a positioned table paginates and its dependent total follows the last row. */
    @Test
    void positionedPaginatedTableKeepsFollowingElementOnItsLastPage() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "pageHeader":[{"id":"brand","type":"TEXT","value":"SALES HEADER",
                                "position":{"x":40,"y":40,"width":300}}],
                 "body":[
                   {"id":"items","type":"TABLE","rowsPath":"rows","paginate":true,
                    "rowHeight":26,"position":{"x":40,"y":130,"width":515},
                    "columns":[{"header":"Item","value":"${name}","wrap":true}]},
                   {"type":"TEXT","value":"TOTAL AFTER TABLE",
                    "position":{"left":{"to":"items","edge":"left","offset":0},
                                "top":{"to":"items","edge":"bottom","offset":12},"width":300}}
                 ]}
                """;
        for (int count : new int[] {0, 2, 24, 25, 50, 51, 52, 60}) {
            List<Map<String, String>> rows = new java.util.ArrayList<>();
            for (int index = 1; index <= count; index++) rows.add(Map.of("name", "Item " + index));
            Path output = directory.resolve("positioned-" + count + ".pdf");
            DataPdf.write(output, jsonc, Map.of("rows", rows));
            try (PDDocument document = PDDocument.load(output.toFile())) {
                if (count >= 25) assertTrue(document.getNumberOfPages() > 1);
                else assertEquals(1, document.getNumberOfPages());
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(document.getNumberOfPages());
                stripper.setEndPage(document.getNumberOfPages());
                String lastPage = stripper.getText(document);
                assertTrue(lastPage.contains("SALES HEADER"));
                assertTrue(lastPage.contains("TOTAL AFTER TABLE"));
                if (count > 0) assertTrue(lastPage.contains("Item " + count));
            }
        }
    }

    @Test
    void repeatsPositionedHeaderIdsAndKeepsPaginatedTableBelowIt() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "pageHeader":[
                   {"id":"brand","type":"TEXT","value":"HEADER EVERY PAGE",
                    "fontSize":12,"position":{"x":40,"y":44,"width":250}},
                   {"id":"rule","type":"LINE","width":1,
                    "position":{"left":{"to":"brand","edge":"left","offset":0},
                                "top":{"to":"brand","edge":"bottom","offset":5},"width":515}}
                 ],
                 "body":[{"type":"TABLE","rowsPath":"rows","rowHeight":28,
                          "columns":[{"header":"Item","value":"${name}"}]}]}
                """;
        List<Map<String, String>> rows = new java.util.ArrayList<>();
        for (int index = 1; index <= 50; index++) rows.add(Map.of("name", "Item " + index));
        Path output = directory.resolve("repeated-positioned-header.pdf");
        DataPdf.write(output, jsonc, Map.of("rows", rows));
        try (PDDocument document = PDDocument.load(output.toFile())) {
            assertTrue(document.getNumberOfPages() > 1);
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document);
                assertTrue(text.contains("HEADER EVERY PAGE"));
                assertTrue(text.contains("Item"));
            }
        }
    }

    @Test
    void rejectsConditionalElementsInsteadOfSilentlyDroppingThem() {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[{"type":"IF","path":"show","body":[
                   {"type":"TEXT","value":"Unexpected"}]}]}
                """;
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> DataPdf.write(directory.resolve("conditional.pdf"), jsonc, Map.of("show", true)));
        assertTrue(error.getMessage().contains("IF"));
    }

    @Test
    void imageAndLineAnchorsFollowTheRenderedImageAndStroke() throws Exception {
        BufferedImage source = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        Path image = directory.resolve("wide.png");
        ImageIO.write(source, "png", image.toFile());
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[
                   {"id":"picture","type":"IMAGE","path":"%s","preserveRatio":true,
                    "position":{"right":{"to":"page","edge":"right","offset":-20},
                                "bottom":{"to":"page","edge":"bottom","offset":-100},
                                "width":100,"height":100}},
                   {"id":"rule","type":"LINE","width":4,
                    "position":{"left":{"to":"picture","edge":"left","offset":0},
                                "top":{"to":"picture","edge":"bottom","offset":10},
                                "width":100}},
                   {"type":"TEXT","value":"After","fontSize":10,
                    "position":{"left":{"to":"rule","edge":"left","offset":0},
                                "top":{"to":"rule","edge":"bottom","offset":10},
                                "width":100}}
                 ]}
                """.formatted(image);
        Path output = directory.resolve("image-line-anchors.pdf");
        DataPdf.write(output, jsonc);
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition after = positions.stream().filter(p -> "A".equals(p.getUnicode()))
                    .findFirst().orElseThrow();
            float pageWidth = document.getPage(0).getMediaBox().getWidth();
            float pageHeight = document.getPage(0).getMediaBox().getHeight();
            float top = after.getYDirAdj()
                    - after.getFont().getFontDescriptor().getAscent() / 1000f * after.getFontSizeInPt();
            assertEquals(pageWidth - 120, after.getXDirAdj(), 1);
            assertEquals(pageHeight - 100 + 10 + 4 + 10, top, 1);
        }
        assertTrue(Files.size(output) > 1_000);
    }

    @Test
    void anchoredLineFillExtendsToPageRightAtResolvedPosition() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[{"type":"LINE","width":4,"fillToRight":true,
                   "position":{"left":{"to":"page","edge":"left","offset":100},
                               "top":{"to":"page","edge":"top","offset":100},
                               "width":20}}]}
                """;
        Path output = directory.resolve("filled-anchor-line.pdf");
        DataPdf.write(output, jsonc);
        try (PDDocument document = PDDocument.load(output.toFile())) {
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 72);
            assertEquals(0x000000, page.getRGB(590, 102) & 0xffffff);
        }
    }

    @Test
    void lineRightAndBottomHandlesResolveItsVisibleEdges() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[
                   {"id":"rule","type":"LINE","width":4,
                    "position":{"right":{"to":"page","edge":"right","offset":-40},
                                "bottom":{"to":"page","edge":"bottom","offset":-40},
                                "width":100}},
                   {"type":"TEXT","value":"After","fontSize":10,
                    "position":{"left":{"to":"rule","edge":"left","offset":0},
                                "top":{"to":"rule","edge":"top","offset":0},
                                "width":100}}
                 ]}
                """;
        Path output = directory.resolve("right-bottom-line.pdf");
        DataPdf.write(output, jsonc);
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition after = positions.stream().filter(p -> "A".equals(p.getUnicode()))
                    .findFirst().orElseThrow();
            float top = after.getYDirAdj()
                    - after.getFont().getFontDescriptor().getAscent() / 1000f * after.getFontSizeInPt();
            assertEquals(document.getPage(0).getMediaBox().getWidth() - 140,
                    after.getXDirAdj(), 1);
            assertEquals(document.getPage(0).getMediaBox().getHeight() - 44, top, 1);
        }
    }

    @Test
    void dependentMovesWhenClientImageHasDifferentAspectRatio() throws Exception {
        Path wide = directory.resolve("client-wide.png");
        Path square = directory.resolve("client-square.png");
        ImageIO.write(new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB), "png", wide.toFile());
        ImageIO.write(new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), "png", square.toFile());
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[
                   {"id":"logo","type":"IMAGE","path":"${picture}","preserveRatio":true,
                    "position":{"left":{"to":"page","edge":"left","offset":40},
                                "top":{"to":"page","edge":"top","offset":100},
                                "width":100,"height":100}},
                   {"type":"TEXT","value":"Below","fontSize":10,
                    "position":{"left":{"to":"logo","edge":"left","offset":0},
                                "top":{"to":"logo","edge":"bottom","offset":10},
                                "width":100}}
                 ]}
                """;
        float wideTop = clientImageDependentTop(jsonc, wide, "wide-result.pdf");
        float squareTop = clientImageDependentTop(jsonc, square, "square-result.pdf");
        assertEquals(50, squareTop - wideTop, 1);
    }

    /** Renders one client image and measures the text anchored beneath it. */
    private float clientImageDependentTop(String jsonc, Path image, String filename) throws Exception {
        Path output = directory.resolve(filename);
        DataPdf.write(output, jsonc, Map.of("picture", image.toString()));
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition below = positions.stream().filter(p -> "B".equals(p.getUnicode()))
                    .findFirst().orElseThrow();
            return below.getYDirAdj()
                    - below.getFont().getFontDescriptor().getAscent() / 1000f * below.getFontSizeInPt();
        }
    }

    @Test
    void rightAndBottomAnchorsPositionOwnEdges() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[{"type":"TEXT","value":"Corner","fontSize":10,
                   "position":{"right":{"to":"page","edge":"right","offset":-40},
                               "bottom":{"to":"page","edge":"bottom","offset":-40},
                               "width":100}}]}
                """;
        Path output = directory.resolve("right-bottom.pdf");
        DataPdf.write(output, jsonc);
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition corner = positions.stream().filter(p -> "C".equals(p.getUnicode())).findFirst().orElseThrow();
            float top = corner.getYDirAdj()
                    - corner.getFont().getFontDescriptor().getAscent() / 1000f * corner.getFontSizeInPt();
            assertEquals(document.getPage(0).getMediaBox().getWidth() - 140, corner.getXDirAdj(), 1);
            assertEquals(document.getPage(0).getMediaBox().getHeight() - 53, top, 1);
        }
    }

    @Test
    void textAnchoredBelowTableMovesWithVariableRows() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[
                   {"id":"items-table","type":"TABLE","rowsPath":"items","rowHeight":22,
                    "position":{"left":{"to":"page","edge":"left","offset":40},
                                "top":{"to":"page","edge":"top","offset":90},"width":300},
                    "columns":[{"header":"Name","value":"${name}","weight":1}]},
                   {"type":"TEXT","value":"Below","fontSize":10,
                    "position":{"left":{"to":"items-table","edge":"left","offset":0},
                                "top":{"to":"items-table","edge":"bottom","offset":10},"width":180}}
                 ]}
                """;
        float oneRow = anchoredTextTop(jsonc, 1);
        float threeRows = anchoredTextTop(jsonc, 3);
        assertEquals(44, threeRows - oneRow, 1);
    }

    private float anchoredTextTop(String jsonc, int count) throws Exception {
        List<Map<String, String>> rows = new ArrayList<>();
        for (int index = 0; index < count; index++) rows.add(Map.of("name", "Row" + index));
        Path output = directory.resolve("anchored-" + count + ".pdf");
        DataPdf.write(output, jsonc, Map.of("items", rows));
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition below = positions.stream().filter(p -> "B".equals(p.getUnicode())).findFirst().orElseThrow();
            assertEquals(40, below.getXDirAdj(), 1);
            return below.getYDirAdj() - below.getFont().getFontDescriptor().getAscent() / 1000f * below.getFontSizeInPt();
        }
    }

    @Test
    void flowingTextPaddingInsetsBothAlignments() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[
                   {"type":"TEXT","value":"LEFT MARK","padding":12,"spacingAfter":10},
                   {"type":"TEXT","value":"RIGHT MARK","padding":12,"align":"RIGHT"}
                 ]}
                """;
        Path output = directory.resolve("padded-text.pdf");
        DataPdf.write(output, jsonc);
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition left = positions.stream().filter(p -> "L".equals(p.getUnicode())).findFirst().orElseThrow();
            TextPosition right = positions.stream().filter(p -> "K".equals(p.getUnicode())).reduce((a, b) -> b).orElseThrow();
            assertEquals(52, left.getXDirAdj(), 1);
            assertEquals(543, right.getXDirAdj() + right.getWidthDirAdj(), 1);
        }
    }

    @Test
    void wrappedTableCellGrowsAndPreservesFullText() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[{"type":"TABLE","rowsPath":"items","rowHeight":22,
                   "columns":[{"header":"Description","value":"${name}","weight":1,"wrap":true}]}]}
                """;
        String description = "Uma descrição longa que precisa ocupar várias linhas sem perder o final do conteúdo";
        Path output = directory.resolve("wrapped-table.pdf");
        DataPdf.write(output, jsonc, Map.of("items", List.of(Map.of("name", description), Map.of("name", "Seguinte"))));
        try (PDDocument document = PDDocument.load(output.toFile())) {
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains("final do conteúdo"));
            assertTrue(text.contains("Seguinte"));
            assertFalse(text.contains("…"));
        }
    }

    @Test
    void absoluteTableFollowsCanvasPositionAfterAbsoluteText() throws Exception {
        String jsonc = """
                {"page":{"size":"A4","margin":40},
                 "fonts":{"regular":"/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                          "bold":"/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"},
                 "body":[
                   {"type":"TEXT","value":"Above","fontSize":11,
                    "position":{"x":40,"y":40,"width":180}},
                   {"type":"TABLE","rowsPath":"items",
                    "position":{"x":40,"y":90,"width":515},
                    "columns":[{"header":"Name","value":"${name}","weight":1}]}
                 ]}
                """;
        Path output = directory.resolve("absolute-table.pdf");
        DataPdf.write(output, jsonc, Map.of("items", List.of(Map.of("name", "Sample"))));
        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition above = positions.stream().filter(p -> "A".equals(p.getUnicode())).findFirst().orElseThrow();
            TextPosition header = positions.stream().filter(p -> "N".equals(p.getUnicode())).findFirst().orElseThrow();
            assertEquals(40, above.getXDirAdj(), 1);
            assertEquals(44, header.getXDirAdj(), 1);
            assertTrue(header.getYDirAdj() > above.getYDirAdj() + 30);
        }
    }

    @Test
    void rendersLineAtAbsoluteTopLeftPosition() throws Exception {
        String jsonc = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "LINE", "width": 4, "color": "#1F29",
                     "position": {"x": 150, "y": 200, "width": 80}}
                  ]
                }
                """;
        Path output = directory.resolve("absolute-line.pdf");

        DataPdf.write(output, jsonc);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 72);
            int minX = page.getWidth(), minY = page.getHeight(), maxX = -1, maxY = -1;
            for (int y = 0; y < page.getHeight(); y++) {
                for (int x = 0; x < page.getWidth(); x++) {
                    int rgb = page.getRGB(x, y);
                    int red = rgb >> 16 & 0xff, green = rgb >> 8 & 0xff, blue = rgb & 0xff;
                    if (red < 40 && green > 200 && blue < 60) {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                    }
                }
            }
            assertEquals(150, minX, 1);
            assertEquals(200, minY, 1);
            assertEquals(229, maxX, 1);
            assertEquals(203, maxY, 1);
        }
    }

    @Test
    void preservesAbsoluteImageRatioInsideTheDeclaredBox() throws Exception {
        BufferedImage source = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, 0xFF0000);
        }
        Path image = directory.resolve("ratio-source.png");
        ImageIO.write(source, "png", image.toFile());
        String jsonc = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "IMAGE", "path": %s, "preserveRatio": true,
                     "position": {"x": 150, "y": 200, "width": 80, "height": 80}}
                  ]
                }
                """.formatted(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(image.toString()));
        Path output = directory.resolve("absolute-image-ratio.pdf");

        DataPdf.write(output, jsonc);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 72);
            int minX = page.getWidth(), minY = page.getHeight(), maxX = -1, maxY = -1;
            for (int y = 0; y < page.getHeight(); y++) {
                for (int x = 0; x < page.getWidth(); x++) {
                    int rgb = page.getRGB(x, y);
                    int red = rgb >> 16 & 0xff, green = rgb >> 8 & 0xff, blue = rgb & 0xff;
                    if (red > 200 && green < 40 && blue < 40) {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                    }
                }
            }
            assertEquals(150, minX, 1);
            assertEquals(200, minY, 1);
            assertEquals(229, maxX, 1);
            assertEquals(239, maxY, 1);
        }
    }

    @Test
    void rendersImageAtAbsoluteTopLeftPositionWithoutMovingFlowCursor() throws Exception {
        BufferedImage source = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, 0xFF0000);
        }
        Path image = directory.resolve("source.png");
        ImageIO.write(source, "png", image.toFile());
        String jsonc = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "IMAGE", "path": %s,
                     "position": {"x": 150, "y": 200, "width": 80, "height": 40}},
                    {"type": "TEXT", "value": "Fluxo", "fontSize": 12}
                  ]
                }
                """.formatted(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(image.toString()));
        Path output = directory.resolve("absolute-image.pdf");

        DataPdf.write(output, jsonc);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 72);
            int minX = page.getWidth(), minY = page.getHeight(), maxX = -1, maxY = -1;
            for (int y = 0; y < page.getHeight(); y++) {
                for (int x = 0; x < page.getWidth(); x++) {
                    int rgb = page.getRGB(x, y);
                    int red = rgb >> 16 & 0xff, green = rgb >> 8 & 0xff, blue = rgb & 0xff;
                    if (red > 200 && green < 40 && blue < 40) {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                    }
                }
            }
            assertEquals(150, minX, 1);
            assertEquals(200, minY, 1);
            assertEquals(229, maxX, 1);
            assertEquals(239, maxY, 1);
            assertTrue(new PDFTextStripper().getText(document).contains("Fluxo"));
        }
    }

    @Test
    void rendersTextAtAbsoluteTopLeftPositionWithoutMovingFlowCursor() throws Exception {
        String jsonc = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "TEXT", "value": "Absoluto", "fontSize": 12,
                     "position": {"x": 150, "y": 200, "width": 120}},
                    {"type": "TEXT", "value": "Fluxo", "fontSize": 12}
                  ]
                }
                """;
        Path output = directory.resolve("absolute-text.pdf");

        DataPdf.write(output, jsonc);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            List<TextPosition> positions = new ArrayList<>();
            new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition text) {
                    positions.add(text);
                    super.processTextPosition(text);
                }
            }.getText(document);
            TextPosition absolute = positions.stream()
                    .filter(position -> "A".equals(position.getUnicode()))
                    .findFirst().orElseThrow();
            TextPosition flow = positions.stream()
                    .filter(position -> "F".equals(position.getUnicode()))
                    .findFirst().orElseThrow();
            assertEquals(150, absolute.getXDirAdj(), 0.5);
            // TextPosition reports the baseline; subtract ascent to recover our top-left contract.
            float renderedTop = absolute.getYDirAdj()
                    - absolute.getFont().getFontDescriptor().getAscent() / 1000f * absolute.getFontSizeInPt();
            assertEquals(200, renderedTop, 1.0);
            assertEquals(36, flow.getXDirAdj(), 0.5);
        }
    }

    @Test
    void rendersJsoncStringWithoutExternalData() throws Exception {
        String jsoncData = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "TEXT", "value": "Documento sem dados externos", "fontSize": 12}
                  ]
                }
                """;
        Path output = directory.resolve("string-template-without-data.pdf");

        DataPdf.write(output, jsoncData);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            assertTrue(new PDFTextStripper().getText(document).contains("Documento sem dados externos"));
        }
    }

    @Test
    void rendersJsoncProvidedAsString() throws Exception {
        String jsonc = """
                {
                  // A String overload must preserve JSONC support.
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "TEXT", "value": "${message}", "fontSize": 12},
                  ],
                }
                """;
        Path output = directory.resolve("string-template.pdf");

        DataPdf.write(output, jsonc, Map.of("message", "Template JSONC em memória"));

        try (PDDocument document = PDDocument.load(output.toFile())) {
            assertTrue(new PDFTextStripper().getText(document).contains("Template JSONC em memória"));
        }
    }

    @Test
    void rendersJsoncDataRepeatsTablesAndPagination() throws Exception {
        String template = """
                {
                  // Layout belongs to data, not to Java coordinates.
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "pageHeader": [
                    {"type": "TEXT", "value": "${title}", "fontSize": 12, "bold": true}
                  ],
                  "body": [
                    {"type": "REPEAT", "path": "groups", "body": [
                      {"type": "TEXT", "value": "${name}", "fontSize": 10},
                      {"type": "TABLE", "rowsPath": "rows", "rowHeight": 20,
                       "columns": [
                         {"header": "${itemHeader}", "value": "${item}", "weight": 3},
                         {"header": "${valueHeader}", "value": "${value}", "weight": 1}
                       ]}
                    ]},
                    {"type": "TEXT", "value": "${footer}", "fontSize": 10}
                  ]
                }
                """;
        List<Map<String, String>> rows = java.util.stream.IntStream.rangeClosed(1, 70)
                .mapToObj(index -> Map.of("item", "Produto " + index, "value", "R$ " + index))
                .toList();
        Map<String, Object> data = Map.of(
                "title", "Pedido orientado a dados",
                "groups", List.of(Map.of("name", "Grupo principal", "itemHeader", "Item", "rows", rows)),
                "valueHeader", "Valor",
                "footer", "Total calculado"
        );
        Path output = directory.resolve("data.pdf");

        DataPdf.write(output, new ByteArrayInputStream(template.getBytes(StandardCharsets.UTF_8)), data);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            String text = new PDFTextStripper().getText(document);
            assertTrue(document.getNumberOfPages() > 1);
            assertEquals(document.getNumberOfPages(), text.split("Pedido orientado a dados", -1).length - 1);
            assertTrue(text.contains("Item"));
            assertTrue(text.contains("Valor"));
            assertFalse(text.contains("${itemHeader}"));
            assertFalse(text.contains("${valueHeader}"));
            assertTrue(text.contains("Produto 70"));
            assertTrue(text.contains("Total calculado"));
        }
    }

    @Test
    void rendersLinesTextAndBrandedTableStyles() throws Exception {
        String template = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 36},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [
                    {"type": "TEXT", "value": "${company}", "fontSize": 16, "bold": true, "color": "#1F4E89"},
                    {"type": "TEXT", "value": "PEDIDO", "fontSize": 14, "bold": true, "align": "RIGHT", "color": "#1F4E89"},
                    {"type": "TEXT", "value": "${date}", "fontSize": 8, "align": "RIGHT"},
                    {"type": "LINE", "width": 22, "color": "#1F4E89", "spacingBefore": 12, "spacingAfter": 2},
                    {"type": "TEXT", "value": "ITENS DO PEDIDO", "bold": true, "color": "#FFFFFF", "padding": 7},
                    {"type": "TABLE", "rowsPath": "items", "headerBackgroundColor": "#1F4E89",
                     "headerTextColor": "#FFFFFF", "borderColor": "#D4DCE8", "alternateRowColor": "#F4F7FB",
                     "columns": [
                       {"header": "Descrição", "value": "${description}", "weight": 3},
                       {"header": "Total", "value": "${total}", "weight": 1, "align": "RIGHT"}
                     ]}
                  ]
                }
                """;
        Map<String, Object> data = Map.of(
                "company", "Minastex",
                "date", "23 de novembro de 2026",
                "items", List.of(Map.of("description", "Painel MDF", "total", "R$ 123,45")));
        Path output = directory.resolve("branded.pdf");

        DataPdf.write(output, new ByteArrayInputStream(template.getBytes(StandardCharsets.UTF_8)), data);

        try (PDDocument document = PDDocument.load(output.toFile())) {
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains("Minastex"));
            assertTrue(text.contains("PEDIDO"));
            assertTrue(text.contains("ITENS DO PEDIDO"));
            assertTrue(text.contains("Painel MDF"));
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 72);
            long bluePixels = java.util.stream.IntStream.range(0, page.getHeight())
                    .mapToLong(y -> java.util.stream.IntStream.range(0, page.getWidth())
                            .filter(x -> {
                                int rgb = page.getRGB(x, y);
                                int r = rgb >> 16 & 0xff, g = rgb >> 8 & 0xff, b = rgb & 0xff;
                                return b > r + 25 && b > g + 10;
                            }).count()).sum();
            assertTrue(bluePixels > 1_000, "A linha e o cabeçalho devem preservar a identidade azul");
        }
    }

    @Test
    void removedLayoutTypesAreRejected() throws Exception {
        String template = """
                {
                  "page": {"size": "A4", "orientation": "PORTRAIT", "margin": 40},
                  "fonts": {
                    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
                    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
                  },
                  "body": [{"type": "%s"}]
                }
                """;
        for (String type : List.of("BAND", "COLUMNS", "SPACER")) {
            String jsonc = template.formatted(type);
            assertThrows(IllegalArgumentException.class,
                    () -> DataPdf.write(directory.resolve(type + ".pdf"), jsonc));
        }
    }
}
