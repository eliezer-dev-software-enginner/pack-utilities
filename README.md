# pack-utilities

Modular Java library (`pack.utilities`) with reusable formatting, validation, date,
currency, and data-driven PDF tools. Building and consuming the artifact requires JDK 21.
The repository includes the Gradle Wrapper, so a separate Gradle installation is unnecessary.

## Features

- `FormatterPack`: phone, postal code, CPF, CNPJ, RG/CPF, and CPF/CNPJ masks, including partial input.
- `ValidatorPack`: e-mail, postal code, phone, CPF, CNPJ, and optional RG/CPF validation.
- `DatePack`: Brazilian date formatting and conversions between dates and Unix milliseconds.
  Overloads without a `ZoneId` use the JVM default time zone.
- `CurrencyPack`: Brazilian real formatting and conversion of cent strings to `BigDecimal`.
- `DataPdf`: JSONC-template PDF generation with text, images, colored rules,
  repetition, styled paginated tables, and repeated page
  headers.

## Installation

Applications normally consume the independently tagged JitPack publications:

```kotlin
repositories { mavenCentral(); maven { url = uri("https://jitpack.io") } }
dependencies {
    implementation("com.github.eliezer-dev-software-enginner.pack-utilities:pack-utilities:v1.0.1")
}
```

The version is a fixed Git tag from this repository. Update consumers only
after the corresponding tag builds successfully on JitPack.

## Local build and usage

From the repository root, with JDK 21:

```sh
./gradlew build publishToMavenLocal
```

On Windows PowerShell, use `./gradlew.bat build publishToMavenLocal`.

Add Maven Local before remote repositories and declare the dependency:

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation("pack.utilities:pack-utilities:1.0.0")
}
```

JPMS consumers must add `requires pack.utilities;` to `module-info.java`. The locally
published artifact contains `module-info.class` and does not depend on JitPack. Rebuild a
consumer after publishing another build with the same version.

```java
import pack.utilities.CurrencyPack;
import pack.utilities.FormatterPack;
import pack.utilities.ValidatorPack;

String postalCode = FormatterPack.formatCep("01310100"); // "01310-100"
boolean valid = ValidatorPack.isValidCep(postalCode);    // true
String reais = CurrencyPack.toBRLCurrency("10.00");
```

Android libraries that need only the input masks can use the Java 17 artifact
without bringing the PDF/Jackson dependencies into the application:

```kotlin
implementation("com.github.eliezer-dev-software-enginner.pack-utilities:pack-formatters:v1.0.1")
```

With Maven Local, its coordinate remains
`pack.utilities:pack-formatters:1.0.0`.

`pack-formatters` contains the same `pack.utilities.FormatterPack` source as the
main artifact; it is a focused runtime variant, not a separate implementation.

## Data-driven PDF

Applications keep document layout in a JSONC resource and pass only the document data:

```java
import pack.utilities.pdf.DataPdf;

try (var template = MyDocument.class.getResourceAsStream("/pdf/order.jsonc")) {
    DataPdf.write(destination, template, Map.of(
            "title", "Order #42",
            "items", List.of(Map.of("name", "Panel", "value", "$50.00"))
    ));
}
```

When the JSONC template is already in memory, pass it directly as a `String`:

```java
DataPdf.write(destination, jsonc);
DataPdf.write(destination, jsonc, data);
```

The two-argument overload renders literal template content without external data.
Use the three-argument overload when the template contains `${field}` expressions.

Templates use `${field}` expressions in `TEXT`, `IMAGE`, and `TABLE` headers/cells. `REPEAT`
iterates over lists, and `pageHeader` is rendered again on every page. Applications
can compose static sections before passing a template to `DataPdf`.

`TEXT` may also declare `position: {x, y, width}` in PDF points measured from the
top-left page corner. Positioned text is independent from the normal vertical flow.
`IMAGE` supports the same absolute coordinate system with
`position: {x, y, width, height}`; its dimensions are exact and it also remains
independent from the vertical flow. `preserveRatio` defaults to `true` and fits
the source image inside that rectangle without distortion.
`LINE` may use `position: {x, y, width}` for an absolute segment; the position
width is its length, while the element-level `width` is its stroke thickness.
Positioned `TEXT` and `TABLE` can also use relative `left`/`right` and `top`/`bottom` anchors
to a page edge or an earlier element ID. A positioned table with `paginate: true`
can continue onto later pages. See the template reference for the schema and
pagination limits.

The library ships DejaVu Sans regular and bold at:

- `/pack/utilities/pdf/fonts/DejaVuSans.ttf`
- `/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf`

See the **[complete DataPdf JSONC template reference](docs/DATA_PDF.md)** for the
root schema, every element and property, path resolution, pagination,
resource loading, errors, limitations, and a full template.

See [`DataPdfTest`](src/test/java/pack/utilities/pdf/DataPdfTest.java) for an executable
template containing repetition, pagination, and a table.

### PDF showcase

The examples below pair an Amigo PDF editable JSONC layout with fictional data
and its rendered PDF. They can be opened in its visual canvas and adapted as
starting points for applications. The sales report keeps its multipage table.

| Example | JSONC layout | Sample data | Rendered PDF |
| --- | --- | --- | --- |
| Service agreement | [contract.jsonc](docs/showcase/contract.jsonc) | [JSON](docs/showcase/contract-data.json) | [contract.pdf](docs/showcase/contract.pdf) |
| Construction-materials sales report (multiple pages) | [sales-report.jsonc](docs/showcase/sales-report.jsonc) | [JSON](docs/showcase/sales-report-data.json) | [sales-report.pdf](docs/showcase/sales-report.pdf) |
| Digital project proposal | [project-proposal.jsonc](docs/showcase/project-proposal.jsonc) | [JSON](docs/showcase/project-proposal-data.json) | [project-proposal.pdf](docs/showcase/project-proposal.pdf) |

Run `./gradlew test --tests pack.utilities.pdf.PdfShowcaseTest --rerun-tasks` to
regenerate the PDFs in `build/reports/pdf-showcase/`. See the
[showcase notes](docs/showcase/README.md) before updating the published copies.

## License

This project is licensed under the [MIT License](LICENSE). The bundled DejaVu
fonts retain their own license in
[`src/main/resources/pack/utilities/pdf/fonts/LICENSE.txt`](src/main/resources/pack/utilities/pdf/fonts/LICENSE.txt).
