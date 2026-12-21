package pack.utilities.pdf;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keeps the published PDF samples reproducible from their JSONC templates and data. */
class PdfShowcaseTest {
    private static final Path SHOWCASE = Path.of("docs/showcase");
    private static final Path OUTPUT = Path.of("build/reports/pdf-showcase");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Generates every sample and checks its content and expected pagination. */
    @Test
    void rendersContractSalesReportAndProjectProposal() throws Exception {
        check("contract", "CONTRATO DE PRESTAÇÃO DE SERVIÇOS", "8. ENCERRAMENTO", 1);
        check("sales-report", "Relatório de vendas", "PV-2648", 2);
        check("project-proposal", "PROPOSTA DE PROJETO", "Semana 8", 1);
    }

    /**
     * Renders one versioned example into the build report and inspects its final PDF text.
     *
     * @param name shared stem of the JSONC, data, and PDF files
     * @param beginning text expected near the start of the document
     * @param ending text expected after the variable-length content
     * @param minimumPages lower bound that guards the report's multipage example
     */
    private static void check(String name, String beginning, String ending, int minimumPages) throws Exception {
        String template = Files.readString(SHOWCASE.resolve(name + ".jsonc"));
        Map<String, Object> data = JSON.readValue(
                SHOWCASE.resolve(name + "-data.json").toFile(), new TypeReference<>() {});
        Path pdf = OUTPUT.resolve(name + ".pdf");
        DataPdf.write(pdf, template, data);
        try (PDDocument document = PDDocument.load(pdf.toFile())) {
            assertTrue(document.getNumberOfPages() >= minimumPages, name);
            for (var page : document.getPages())
                assertTrue(page.getMediaBox().getWidth() < page.getMediaBox().getHeight(), name + " portrait page");
            if (name.equals("project-proposal")) assertEquals(1, document.getNumberOfPages());
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains(beginning), name + " title");
            assertTrue(text.contains(ending), name + " ending");
            if (name.equals("sales-report")) {
                PDFTextStripper lastPage = new PDFTextStripper();
                lastPage.setStartPage(document.getNumberOfPages());
                lastPage.setEndPage(document.getNumberOfPages());
                assertTrue(lastPage.getText(document).contains("TOTAL DO PERÍODO"));
            }
        }
    }
}
