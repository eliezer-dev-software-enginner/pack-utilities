# PDF showcase

These three fictional documents demonstrate positioned elements, relative anchors,
repeated page headers, styled tables, and automatic pagination in `DataPdf`.
Their JSONC files can be loaded and edited in the Amigo PDF visual canvas.

| Document | Template | Data | PDF |
| --- | --- | --- | --- |
| Service agreement | [contract.jsonc](contract.jsonc) | [contract-data.json](contract-data.json) | [contract.pdf](contract.pdf) |
| Construction-materials sales report | [sales-report.jsonc](sales-report.jsonc) | [sales-report-data.json](sales-report-data.json) | [sales-report.pdf](sales-report.pdf) |
| Digital project proposal | [project-proposal.jsonc](project-proposal.jsonc) | [project-proposal-data.json](project-proposal-data.json) | [project-proposal.pdf](project-proposal.pdf) |

The sales report spans two pages. Its table header and the document header
repeat as rows continue onto the second page. The total follows the last row.
All names and transactions are fictional.

In Amigo PDF, choose **Carregar layout** and select a JSONC file. Use
**Inserir simulação** to apply the matching `-data.json` file, then **Prévia PDF**
to render the full document. The canvas edits the first page; the PDF preview
shows every page of a paginated table.

To regenerate the PDFs from the repository root, run:

```sh
./gradlew test --tests pack.utilities.pdf.PdfShowcaseTest --rerun-tasks
cp build/reports/pdf-showcase/*.pdf docs/showcase/
```

The test checks the rendered content and pagination before the copy. Review the
new PDFs before committing them alongside their templates and data.
