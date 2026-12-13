# DataPdf JSONC template reference

`DataPdf` renders a PDF from two independent inputs:

1. a JSONC template that owns the document layout; and
2. an arbitrary Java object that owns the document data.

The renderer is intentionally data-driven. Application code maps its domain to
plain objects, records, maps, and lists; the template controls pages, fonts,
text, images, rules, conditional sections, repeated sections, and tables.

## Flow templates and visual editors

`DataPdf` supports both flowing elements and elements with absolute `position`.
They have different pagination rules. A flowing `TABLE` can continue on later
pages and repeat the `pageHeader`; an absolute `TABLE` must fit on one page.
Converting a flowing order template to absolute coordinates can therefore
change the document, even when the first page looks similar. An editor must
preserve unsupported flow constructs rather than discard them on save.

For an editor that gives each element one visibility condition, calculate a
single boolean in the caller's data map. For example, `podeExibirPix` can mean
that bank details are enabled, bank text is present, and the PIX key is present.
Then use one `IF` with `"path": "podeExibirPix"` around that element.

```java
import pack.utilities.pdf.DataPdf;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

final class InvoicePdf {
    private static final String TEMPLATE = "/pdf/invoice.jsonc";

    static void write(Path destination, Invoice invoice) throws IOException {
        Map<String, Object> data = Map.of(
                "title", "Invoice #" + invoice.number(),
                "customer", Map.of("name", invoice.customerName()),
                "items", invoice.items().stream().map(item -> Map.of(
                        "description", item.description(),
                        "quantity", item.quantity().toPlainString(),
                        "total", item.formattedTotal()
                )).toList(),
                "notes", invoice.notes(),
                "showNotes", !invoice.notes().isBlank()
        );

        try (InputStream template = InvoicePdf.class.getResourceAsStream(TEMPLATE)) {
            if (template == null) throw new IOException("Missing template: " + TEMPLATE);
            DataPdf.write(destination, template, data);
        }
    }
}
```

`DataPdf.write` creates missing parent directories, creates one PDF document per
call, and closes all resources that it opens. The caller owns and must close the
template `InputStream`.

If the JSONC template is already available in memory, use the `String` overload:

```java
DataPdf.write(destination, jsonc);
DataPdf.write(destination, jsonc, data);
```

The two-argument overload uses an empty data object, so it is intended for JSONC
templates with literal content. Use the three-argument overload for `${field}` expressions.

## JSONC syntax

Templates accept standard JSON plus:

- JavaScript-style line comments: `// comment`;
- JavaScript-style block comments: `/* comment */`; and
- trailing commas.

The parser does not document support for YAML comments or unquoted property
names. Use quoted JSON property names and values.

## Complete template structure

```jsonc
{
  "page": {
    "size": "A4",
    "orientation": "PORTRAIT",
    "margin": 42
  },
  "fonts": {
    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
  },
  "pageHeader": [
    {
      "type": "TEXT",
      "value": "${title}",
      "fontSize": 11,
      "bold": true,
      "align": "RIGHT",
      "spacingAfter": 8
    }
  ],
  "body": [
    {
      "type": "TEXT",
      "value": "Customer: ${customer.name}",
      "fontSize": 16,
      "bold": true,
      "spacingAfter": 10
    },
    {
      "type": "TABLE",
      "rowsPath": "items",
      "rowHeight": 22,
      "fontSize": 9,
      "headerFontSize": 9,
      "cellPadding": 4,
      "spacingAfter": 12,
      "columns": [
        { "header": "Description", "value": "${description}", "weight": 4 },
        { "header": "Quantity", "value": "${quantity}", "weight": 1 },
        { "header": "Total", "value": "${total}", "weight": 1 }
      ]
    },
    {
      "type": "IF",
      "path": "showNotes",
      "body": [
        { "type": "LINE" },
        { "type": "TEXT", "value": "${notes}" }
      ]
    }
  ]
}
```

The root properties `page`, `fonts`, and `body` are required. `pageHeader` is
optional.

## Root properties

### `page`

| Property | Type | Default | Accepted values and behavior |
| --- | --- | --- | --- |
| `size` | string | `A4` | `A3`, `A4`, or `LETTER`, case-insensitive. Any other value currently falls back to `A4`. |
| `orientation` | string | portrait | `LANDSCAPE`, case-insensitive, rotates the selected page size. Any other value uses portrait orientation. |
| `margin` | number | `42` | One margin, in PDF points, applied to all four sides. |

One PDF point is 1/72 inch. The writable width is the page width minus twice the
margin.

### `fonts`

| Property | Type | Required | Behavior |
| --- | --- | --- | --- |
| `regular` | string | yes | Classpath resource used for regular text. |
| `bold` | string | no | Classpath resource used for bold text. Defaults to `regular`. |

Fonts are loaded as embedded TrueType/OpenType resources through PDFBox. Resource
lookup first uses the current thread context class loader and then the
`DataPdf` class loader. The library includes:

- `/pack/utilities/pdf/fonts/DejaVuSans.ttf`
- `/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf`

Use a font containing every glyph that the document may render. A missing font
resource fails generation with `IOException`.

### `pageHeader`

`pageHeader` is an optional array of normal elements. It is rendered at the top
of every page, including pages created by automatic table or content pagination.
Expressions in a page header always resolve against the root data object.

Keep the header shorter than the available page height. Page breaks are disabled
while the header itself is being rendered, so an oversized header is not split.

### `body`

`body` is the required array of document elements, rendered from top to bottom.
Elements may cause automatic page breaks when their required height would cross
the bottom margin.

### Absolute text positioning

`TEXT` supports an optional `position` object. Coordinates are PDF points measured
from the top-left corner of the page, matching the coordinate system normally used
by visual editors:

```jsonc
{
  "type": "TEXT",
  "value": "Positioned text",
  "fontSize": 11,
  "position": { "x": 180, "y": 96, "width": 160 }
}
```

`x` and `y` are required non-negative numbers. `width` is optional and defaults to
the remaining page width; when present it must be positive. Positioned text does
not move the normal flow cursor and does not trigger automatic pagination. Elements
without `position` preserve the existing top-to-bottom flow behavior.

## Data paths and expressions

An expression has the form `${path.to.value}`:

```jsonc
{ "type": "TEXT", "value": "Customer: ${customer.name}" }
```

Paths use dots to descend through object properties or map keys. Array indexes
are not a documented path feature. The special path `.` resolves to the current
context when used as an element path.

During `REPEAT` and table row rendering, lookup follows this order:

1. the current repeated item or table row; then
2. the root data object when that path is missing locally.

This permits a repeated item to combine local fields with root fields:

```jsonc
{
  "type": "REPEAT",
  "path": "items",
  "body": [
    { "type": "TEXT", "value": "${description} — ${company.currency}" }
  ]
}
```

Only scalar JSON values are inserted into text. Missing paths, objects, arrays,
and `null` interpolate as an empty string. Java data is converted to a Jackson
JSON tree, so maps, records, JavaBeans, lists, booleans, strings, numbers, and
other Jackson-compatible objects can be supplied.

## Element reference

Every element requires `type`. Type names are case-insensitive. Supported types
are `TEXT`, `IMAGE`, `LINE`, `SPACER`, `TABLE`, `COLUMNS`, `REPEAT`, and
`IF`. An unknown or missing type throws `IllegalArgumentException`.
`BAND` remains accepted only for compatibility with existing templates.

### `TEXT`

Renders interpolated text and wraps it to the writable page width.

```jsonc
{
  "type": "TEXT",
  "value": "Invoice ${number}",
  "fontSize": 14,
  "bold": true,
  "align": "CENTER",
  "spacingAfter": 10
}
```

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `value` | string | `""` | Text with optional `${...}` expressions. |
| `fontSize` | number | `10` | Font size in points. |
| `bold` | boolean | `false` | Uses the configured bold font. |
| `align` | string | `LEFT` | `LEFT`, `CENTER`, or `RIGHT`, case-insensitive. Unknown values use left alignment. |
| `color` | string | `#000000` | Text color as `#RRGGBB`, `#RGB` or `#RGBA`; alpha is ignored. Invalid values fall back to black. |
| `padding` | number | `0` | Horizontal inset in points on both sides of flowing text; also limits wrapping. |
| `spacingAfter` | number | `7` | Vertical space in points after the final rendered line. |

Carriage returns and line feeds are converted to spaces. Remaining whitespace is
normalized while wrapping. Explicit multiline text is not preserved.

### `BAND` (deprecated)

`BAND` is retained so existing templates keep rendering, but it should not be
used in new templates. Compose `LINE` for the horizontal visual element and a
separate `TEXT` when a label is required. This separates the rule from its
content and matches visual editors that position both elements independently.
For a filled section header, use a thick `LINE` and place a white `TEXT`
over its stroke. Set `TEXT.padding` for the inset. Use `SPACER` and
`spacingAfter` to position the text and preserve the vertical flow.

```jsonc
[
  { "type": "SPACER", "height": 11 },
  { "type": "LINE", "width": 22, "color": "#1F4E89", "spacingAfter": 2.5 },
  { "type": "TEXT", "value": "ORDER ITEMS", "fontSize": 9,
    "bold": true, "color": "#FFFFFF", "padding": 7,
    "spacingAfter": 7.5 }
]
```

The `LINE` stroke is centered on the flow cursor. The preceding spacer places
its upper edge at the desired section start; `spacingAfter` on the line moves
the text baseline into the stroke. These are independent elements, so keep
them together when editing a template.

```jsonc
{
  "type": "BAND",
  "value": "ORDER ITEMS",
  "height": 24,
  "backgroundColor": "#1F4E89",
  "color": "#FFFFFF",
  "fontSize": 10,
  "bold": true,
  "align": "LEFT",
  "fitMode": "ELLIPSIS",
  "padding": 7,
  "spacingAfter": 8
}
```

Text that exceeds the band width is truncated with an ellipsis by default. Set
`fitMode` to `SHRINK` when the complete value is mandatory, such as a financial
total; the renderer reduces the font size just enough to preserve the entire
text. `color` and `backgroundColor` accept `#RRGGBB`, `#RGB` and `#RGBA` values; alpha is ignored in PDF output.

### `IMAGE`

Renders an image loaded from a local filesystem path, with an optional classpath
fallback.

```jsonc
{
  "type": "IMAGE",
  "path": "${company.logoPath}",
  "fallbackResource": "/assets/default-logo.png",
  "maxWidth": 120,
  "maxHeight": 60,
  "align": "CENTER",
  "spacingAfter": 8
}
```

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `path` | string | `""` | Interpolated local filesystem path. |
| `fallbackResource` | string | `""` | Literal classpath resource used when `path` is empty or is not a regular file. This property is not interpolated. |
| `maxWidth` | number | `120` | Maximum rendered width in points. |
| `maxHeight` | number | `60` | Maximum rendered height in points. |
| `align` | string | `LEFT` | `LEFT`, `CENTER`, or `RIGHT`. |
| `spacingAfter` | number | `8` | Vertical space after the image. |

The aspect ratio is preserved. The current scale calculation may enlarge an
image when both source dimensions are below the configured maxima. HTTP URLs,
data URLs, and `file:` URIs are not fetched or decoded; pass a filesystem path.
If neither the path nor fallback yields bytes, the element renders nothing.

Visual editors may opt into absolute placement by replacing the flow sizing
properties with `position`:

```jsonc
{
  "type": "IMAGE",
  "fallbackResource": "/assets/default-logo.png",
  "preserveRatio": true,
  "position": { "x": 40, "y": 60, "width": 100, "height": 80 }
}
```

All four values are PDF points. `x` and `y` are measured from the page's
top-left corner, while `width` and `height` are required positive dimensions.
The complete rectangle must remain inside the page. `preserveRatio` defaults to
`true`; when enabled, the image is scaled to fit inside the rectangle and keeps
its top-left anchor at `x/y`. When `false`, the image fills the rectangle and may
be stretched. An absolute image does not move the normal flow cursor and
ignores `maxWidth`, `maxHeight`, `align`, and `spacingAfter`.

`maxWidth` and `maxHeight` apply to the complete image canvas. White or
transparent margins embedded in the source file therefore consume layout space
and make the visible artwork appear smaller or farther from the page edge. Trim
those margins in a dedicated document asset when precise sizing and alignment
matter; keep the original brand asset unchanged when it is used elsewhere.

### `LINE`

Draws a horizontal rule across the writable page width.

```jsonc
{ "type": "LINE", "width": 0.75, "spacingAfter": 10 }
```

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `width` | number | `0.5` | Stroke width in points. |
| `color` | string | `#000000` | Stroke color as `#RRGGBB`, `#RGB` or `#RGBA`; alpha is ignored. |
| `spacingAfter` | number | `8` | Vertical space after the rule. |

Visual editors may position a line independently from the vertical flow:

```jsonc
{
  "type": "LINE",
  "width": 2,
  "color": "#1F2937",
  "position": { "x": 40, "y": 120, "width": 180 }
}
```

Inside `position`, `width` is the horizontal length measured from `x`. The
element-level `width` remains the stroke thickness. Coordinates use PDF points
from the page's top-left corner. The complete stroke must remain inside the page;
an absolute line does not move the normal flow cursor and ignores
`spacingAfter`.

### `SPACER`

Consumes vertical space.

```jsonc
{ "type": "SPACER", "height": 16 }
```

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `height` | number | `12` | Vertical space in points. |

### `TABLE`

Renders a fixed-height header row followed by zero or more data rows.

```jsonc
{
  "type": "TABLE",
  "rowsPath": "items",
  "rowHeight": 22,
  "fontSize": 9,
  "headerFontSize": 9,
  "cellPadding": 4,
  "spacingAfter": 12,
  "columns": [
    { "header": "Item", "value": "${name}", "weight": 3 },
    { "header": "Value", "value": "${formattedValue}", "weight": 1 }
  ]
}
```

Table properties:

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `rowsPath` | string | `""` | Path to an array, resolved against the current context and then the root. A non-array renders no table. |
| `position` | object | none | Optional `{ "x": 40, "y": 90, "width": 515 }` in PDF points from the page's top-left. Draws the table at that location without moving the flow cursor; the complete table must fit on one page. |
| `columns` | array | none | Column definitions. An absent or empty array renders no table. |
| `rowHeight` | number | `22` | Header height and minimum data-row height. |
| `fontSize` | number | `9` | Data-cell font size. |
| `headerFontSize` | number | `fontSize` | Header font size. |
| `cellPadding` | number | `4` | Horizontal cell padding. |
| `spacingAfter` | number | `0` | Vertical space after the table. |
| `headerBackgroundColor` | string | `#EEEEEE` | Header fill as `#RRGGBB`. |
| `headerTextColor` | string | `#000000` | Header text color as `#RRGGBB`. |
| `textColor` | string | `#000000` | Body text color as `#RRGGBB`. |
| `alternateRowColor` | string | none | Optional fill for odd body rows. |
| `borderColor` | string | `#000000` | Cell border color as `#RRGGBB`. |
| `borderWidth` | number | `0.5` | Cell border width in points. |
| `showBorders` | boolean | `true` | Whether cell borders are drawn. |

Column properties:

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `header` | string | `""` | Header text with expressions resolved against the table context, then root data. |
| `value` | string | `""` | Cell text with expressions resolved against the row, then root data. |
| `weight` | number | `1` | Relative share of the writable table width. |
| `align` | string | `LEFT` | Cell alignment: `LEFT`, `CENTER`, or `RIGHT`. |
| `wrap` | boolean | `false` | Wraps the complete cell text and grows its data row to fit. |

Column widths are proportional. For weights `3` and `1`, the first column uses
75% and the second uses 25% of the writable width.

Headers use the bold font. By default, cell text is truncated with `…` when it
exceeds the available width. Set `wrap: true` on a column to keep the complete
text; that row grows as needed. Wrapped whitespace is normalized to spaces.

When the next row would cross the bottom margin, `DataPdf` starts a new page,
renders `pageHeader`, and repeats the table header before continuing the rows.

### `COLUMNS`

Renders independent vertical bodies side by side, then continues below the
lowest column. This is intended for compact headers, customer summaries and
commercial-condition blocks.

```jsonc
{
  "type": "COLUMNS",
  "gap": 16,
  "minHeight": 48,
  "spacingAfter": 10,
  "columns": [
    { "weight": 2, "body": [
      { "type": "TEXT", "value": "${customer.name}", "bold": true }
    ]},
    { "weight": 1, "body": [
      { "type": "TEXT", "value": "${date}", "align": "RIGHT" }
    ]}
  ]
}
```

`weight` controls the relative width and `gap` is measured in points.
`minHeight` reserves enough vertical space before the block starts. A `COLUMNS`
block cannot cross a page boundary; keep its content compact and choose a
`minHeight` that covers the tallest column. Nested tables that require pagination
should remain outside columns.

### `REPEAT`

Renders a nested body once for every item in an array.

```jsonc
{
  "type": "REPEAT",
  "path": "groups",
  "body": [
    { "type": "TEXT", "value": "${name}", "bold": true },
    { "type": "TABLE", "rowsPath": "items", "columns": [
      { "header": "Item", "value": "${description}" }
    ]}
  ]
}
```

| Property | Type | Required | Behavior |
| --- | --- | --- | --- |
| `path` | string | yes | Path to an array. A missing or non-array value renders nothing. |
| `body` | array | yes | Elements rendered with each array item as the current context. |

Nested `REPEAT`, `IF`, and `TABLE` elements are supported.

### `IF`

Conditionally renders a nested body.

```jsonc
{
  "type": "IF",
  "path": "status",
  "equals": "PAID",
  "body": [
    { "type": "TEXT", "value": "Paid", "bold": true }
  ]
}
```

| Property | Type | Required | Behavior |
| --- | --- | --- | --- |
| `path` | string | yes | Value tested against the current context, then root data. |
| `equals` | string | no | When present, visibility is an exact, case-sensitive comparison with the value converted to text. |
| `body` | array | yes | Elements rendered when the condition is true. |

Without `equals`, truthiness is:

- boolean: `true` is visible;
- number: any non-zero value is visible;
- string: any non-blank value is visible;
- missing or `null`: hidden;
- object or array: currently hidden because they do not produce scalar text.

Use an explicit boolean such as `showBankDetails` when testing whether a
collection or object should appear.

## Pagination behavior

The renderer maintains one vertical cursor and creates a new page when the next
element would cross the bottom margin.

- `TEXT` estimates the complete wrapped block before rendering it.
- `IMAGE` estimates the scaled image height.
- `SPACER` and `LINE` check their required height.
- `TABLE` paginates between rows and repeats its header.
- `pageHeader` is rendered on every page before body content resumes.

A single text block, image, spacer, or table row taller than the writable page
height is not split internally. Keep individual elements within the page area.

## Resource and output behavior

- `destination` and `template` must be non-null.
- Missing destination parent directories are created automatically.
- Fonts and fallback images are loaded from the classpath.
- The output file is replaced by PDFBox when generation succeeds.
- Each call creates an independent `PDDocument`; do not mutate input data while
  another thread is serializing it.
- PDF generation performs file I/O and font/image processing. Desktop
  applications should run it outside the UI thread and return completion or
  failure messages on the UI dispatcher.

## Validation and errors

The renderer performs structural validation for the three required root fields:

- missing or non-object `page` → `IllegalArgumentException`;
- missing or non-object `fonts` → `IllegalArgumentException`;
- missing or non-array `body` → `IllegalArgumentException`.

Other relevant failures include:

- unknown element type → `IllegalArgumentException`;
- invalid JSONC or unreadable template → `IOException` from Jackson;
- missing/blank font or fallback resource → `IOException`;
- invalid or unsupported image bytes → `IOException` from PDFBox;
- unwritable destination → `IOException`.

Some optional structures intentionally render nothing instead of failing, such
as a `REPEAT` with a non-array path, a table with no rows array, or an image with
neither a valid file nor fallback.

## Current limitations

The current JSONC API does not provide:

- page footers or page-number expressions;
- free-form vector drawing or per-cell table styles;
- per-side margins or padding;
- hyperlinks or clickable buttons;
- remote image downloading or data-URL decoding;
- explicit page-break elements;
- row/column spanning;
- wrapped or variable-height table cells;
- preservation of explicit line breaks in `TEXT`; or
- a schema file that editors can use for completion.

Treat these as unsupported capabilities rather than undocumented properties.
Extend `DataPdf` and its tests before publishing templates that depend on them.

## Full example

```jsonc
{
  // src/main/resources/pdf/invoice.jsonc
  "page": { "size": "A4", "orientation": "PORTRAIT", "margin": 42 },
  "fonts": {
    "regular": "/pack/utilities/pdf/fonts/DejaVuSans.ttf",
    "bold": "/pack/utilities/pdf/fonts/DejaVuSans-Bold.ttf"
  },
  "pageHeader": [
    { "type": "TEXT", "value": "${title}", "fontSize": 10, "bold": true, "align": "RIGHT" },
    { "type": "LINE", "spacingAfter": 10 }
  ],
  "body": [
    {
      "type": "IMAGE",
      "path": "${company.logoPath}",
      "fallbackResource": "/assets/default-logo.png",
      "maxWidth": 120,
      "maxHeight": 60,
      "spacingAfter": 8
    },
    { "type": "TEXT", "value": "${company.name}", "fontSize": 18, "bold": true, "spacingAfter": 3 },
    { "type": "TEXT", "value": "Customer: ${customer.name}", "fontSize": 11, "spacingAfter": 8 },
    { "type": "LINE", "spacingAfter": 12 },
    {
      "type": "REPEAT",
      "path": "groups",
      "body": [
        { "type": "TEXT", "value": "${name}", "fontSize": 12, "bold": true, "spacingAfter": 4 },
        {
          "type": "TABLE",
          "rowsPath": "items",
          "rowHeight": 22,
          "fontSize": 9,
          "cellPadding": 4,
          "spacingAfter": 12,
          "columns": [
            { "header": "Description", "value": "${description}", "weight": 4 },
            { "header": "Qty.", "value": "${quantity}", "weight": 1 },
            { "header": "Value", "value": "${value}", "weight": 1 }
          ]
        }
      ]
    },
    { "type": "SPACER", "height": 6 },
    { "type": "TEXT", "value": "Total: ${total}", "fontSize": 16, "bold": true, "align": "RIGHT" },
    {
      "type": "IF",
      "path": "showNotes",
      "body": [
        { "type": "SPACER", "height": 8 },
        { "type": "TEXT", "value": "Notes", "fontSize": 10, "bold": true, "spacingAfter": 3 },
        { "type": "TEXT", "value": "${notes}", "fontSize": 9 }
      ]
    },
  ]
}
```

For an executable pagination example, see
[`DataPdfTest`](../src/test/java/pack/utilities/pdf/DataPdfTest.java).
