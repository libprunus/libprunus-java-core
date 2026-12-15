package org.libprunus.document.word.fixture

import org.apache.poi.xssf.usermodel.XSSFWorkbook

final class SpreadsheetFixture {

    private SpreadsheetFixture() {}

    static byte[] workbook() {
        ByteArrayOutputStream output = new ByteArrayOutputStream()
        new XSSFWorkbook().withCloseable { workbook ->
            workbook.createSheet('Data').createRow(0).createCell(0).setCellValue('Canvas totes')
            workbook.write(output)
        }
        output.toByteArray()
    }
}
