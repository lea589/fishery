package cn.fishery.modules.reporting;

import static cn.fishery.modules.reporting.ReportData.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ReportFiles {
    static final String TEMPLATE="演示版 1.0";
    @Value("${fishery.report.font:C:/Windows/Fonts/simhei.ttf}") String font;
    @Value("${fishery.analytics.simulated:false}") boolean simulated;

    byte[] render(Scope s,Table table,int revision)throws IOException{
        var f=s.filter();
        String heading=f.kind().title+(revision>0?"    "+f.start().getYear()+" 年第 "+((f.start().getMonthValue()-1)/3+1)+" 季度    V"+revision:"");
        String period=f.start()+" 至 "+f.end()+"    "+s.area();
        String generated="生成于 "+LocalDateTime.now(ZONE).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            +" 北京时间    "+TEMPLATE+(simulated?"    教学数据":"");
        try(var out=new ByteArrayOutputStream()){
            if(revision==0){
                try(var book=new XSSFWorkbook()){
                    var sheet=book.createSheet(f.kind().title);
                    var style=book.createCellStyle();
                    var bold=book.createFont();
                    bold.setBold(true);
                    bold.setColor(IndexedColors.WHITE.getIndex());
                    style.setFont(bold);
                    style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
                    style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
                    String[] columns=table.columns().split(" ");
                    var header=sheet.createRow(0);
                    for(int i=0;i<columns.length;i++){
                        var cell=header.createCell(i);
                        cell.setCellValue(columns[i]);
                        cell.setCellStyle(style);
                        sheet.setColumnWidth(i,(columns[i].equals("违规事实")?54:24)*256);
                    }
                    sheet.createFreezePane(1,1);
                    int n=0;
                    for(var values:table.rows()){
                        var row=sheet.createRow(++n);
                        for(int j=0;j<values.size();j++)row.createCell(j).setCellValue(values.get(j));
                    }
                    var info=book.createSheet("统计口径");
                    info.setColumnWidth(0,100*256);
                    int line=0;
                    for(String value:List.of(heading,period,generated,"记录数 "+n,"船型 "+f.type()+"    作业方式 "+f.operation(),
                        "查询时刻 "+f.cutoff().withNano(0).toString().replace('T',' ')))
                        info.createRow(line++).createCell(0).setCellValue(value);
                    book.write(out);
                }
            }else{
                try(var doc=new PDDocument()){
                    var page=new PDPage(PDRectangle.A4);
                    doc.addPage(page);
                    var face=PDType0Font.load(doc,new File(font));
                    try(var pen=new PDPageContentStream(doc,page)){
                        pen.setNonStrokingColor(.06f,.22f,.39f);
                        text(pen,face,heading,48,760,20);
                        text(pen,face,period,48,714,12);
                        text(pen,face,generated,48,680,11);
                        var rows=new ArrayList<List<String>>();
                        rows.add(Arrays.asList(table.columns().split(" ")));
                        rows.addAll(table.rows());
                        int y=612;
                        for(var row:rows){
                            pen.setStrokingColor(.75f,.81f,.88f);
                            pen.moveTo(48,y-14);pen.lineTo(544,y-14);pen.stroke();
                            for(int i=0;i<4;i++)text(pen,face,row.get(i),new int[]{54,254,346,440}[i],y,13);
                            y-=48;
                        }
                        text(pen,face,"首次合规按航次首次有效提交计算。首响时效只统计已到期工单。",48,190,11);
                        text(pen,face,"在册及证照取季末快照。有效违规不含撤销记录。无分母时不计算比率。",48,166,11);
                    }
                    doc.save(out);
                }
            }
            return out.toByteArray();
        }
    }
    private static void text(PDPageContentStream pen,PDType0Font font,String value,int x,int y,int size)throws IOException{
        float width=font.getStringWidth(value)/1000;
        pen.beginText();
        pen.setFont(font,Math.min(size,(550-x)/width));
        pen.newLineAtOffset(x,y);
        pen.showText(value);
        pen.endText();
    }
}
