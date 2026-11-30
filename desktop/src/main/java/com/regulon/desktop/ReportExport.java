package com.regulon.desktop;

import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;

/** Dependency-free snapshot exports. PDF pages embed rendered text so Unicode names remain intact. */
final class ReportExport {
    private ReportExport() { }
    private interface Writer { void write(Path file) throws IOException; }
    private static void atomic(Path path, Writer work) throws IOException {
        Path target=path.toAbsolutePath().normalize();
        Path temporary=Files.createTempFile(target.getParent(),"regulon-export-",".tmp");
        try {work.write(temporary);try{Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING);}}
        finally {Files.deleteIfExists(temporary);}
    }
    static void xlsx(Path path,List<List<String>> rows) throws IOException { atomic(path,p->writeXlsx(p,rows)); }
    private static void writeXlsx(Path path,List<List<String>> rows) throws IOException {
        int columns=rows.stream().mapToInt(List::size).max().orElse(1);
        if(columns>16384||rows.size()>1048576)throw new IOException("Report exceeds Excel worksheet limits");
        try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
            entry(zip,"[Content_Types].xml","""
                <?xml version="1.0" encoding="UTF-8"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>
                """);
            entry(zip,"_rels/.rels","""
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>
                """);
            entry(zip,"xl/workbook.xml","""
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Report" sheetId="1" r:id="r1"/></sheets></workbook>
                """);
            entry(zip,"xl/_rels/workbook.xml.rels","""
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="r2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>
                """);
            entry(zip,"xl/styles.xml","""
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF087F8C"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="2"><xf fontId="0" fillId="0" borderId="0" xfId="0"><alignment vertical="top" wrapText="1"/></xf><xf fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"><alignment wrapText="1"/></xf></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>
                """);
            var xml=new StringBuilder("<worksheet xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'><sheetViews><sheetView workbookViewId='0'><pane ySplit='1' topLeftCell='A2' state='frozen'/></sheetView></sheetViews><cols>");
            for(int c=0;c<columns;c++){int max=12;for(var row:rows)if(c<row.size())max=Math.max(max,Objects.toString(row.get(c),"").length());xml.append("<col min='").append(c+1).append("' max='").append(c+1).append("' width='").append(Math.min(55,max+2)).append("' customWidth='1'/>");}
            xml.append("</cols><sheetData>");
            for(int r=0;r<rows.size();r++){xml.append("<row r='").append(r+1).append("'>");var row=rows.get(r);for(int c=0;c<row.size();c++)xml.append("<c r='").append(column(c)).append(r+1).append("' s='").append(r==0?1:0).append("' t='inlineStr'><is><t xml:space='preserve'>").append(escape(row.get(c))).append("</t></is></c>");xml.append("</row>");}
            xml.append("</sheetData>");if(!rows.isEmpty())xml.append("<autoFilter ref='A1:").append(column(Math.max(0,columns-1))).append(rows.size()).append("'/>");
            entry(zip,"xl/worksheets/sheet1.xml",xml.append("</worksheet>").toString());
        }
    }
    private static String column(int index){var result=new StringBuilder();for(int n=index+1;n>0;n=(n-1)/26)result.insert(0,(char)('A'+(n-1)%26));return result.toString();}
    private static String escape(String value){String s=Objects.toString(value,"");return s.codePoints().filter(c->c==9||c==10||c==13||(c>=32&&c<=0xD7FF)||(c>=0xE000&&c<=0xFFFD)||(c>=0x10000&&c<=0x10FFFF)).collect(StringBuilder::new,StringBuilder::appendCodePoint,StringBuilder::append).toString().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
    private static void entry(ZipOutputStream zip,String name,String value)throws IOException{zip.putNextEntry(new ZipEntry(name));zip.write(value.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
    static void pdf(Path path,List<List<String>> rows)throws IOException {atomic(path,p->writePdf(p,rows));}
    private static void writePdf(Path path,List<List<String>> rows)throws IOException {
        var pages=new ArrayList<byte[]>();var font=new Font("SansSerif",Font.PLAIN,18);
        var image=new BufferedImage(1684,1190,BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();
        try {
            g.setFont(font);var metrics=g.getFontMetrics();var lines=new ArrayList<String>();
            for(var row:rows){String text=String.join("  |  ",row.stream().map(v->Objects.toString(v,"").replace('\n',' ').replace('\r',' ')).toList());
                StringBuilder line=new StringBuilder();for(int cp:text.codePoints().toArray()){String next=new String(Character.toChars(cp));if(metrics.stringWidth(line+next)>1550&&line.length()>0){lines.add(line.toString());line.setLength(0);}line.append(next);}lines.add(line.toString());lines.add("");}
            int count=Math.max(1,(lines.size()+37)/38);
            for(int page=0;page<count;page++){
                g.setColor(Color.WHITE);g.fillRect(0,0,1684,1190);g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(new Color(16,29,48));g.setFont(new Font("SansSerif",Font.BOLD,26));g.drawString("REGULON / OPERATIONAL REPORT",64,65);
                g.setColor(new Color(8,127,140));g.fillRect(64,86,1556,3);g.setFont(font);g.setColor(new Color(22,38,60));
                for(int i=page*38;i<Math.min(lines.size(),(page+1)*38);i++)g.drawString(lines.get(i),64,130+(i-page*38)*26);
                g.setColor(Color.GRAY);g.setFont(new Font("SansSerif",Font.PLAIN,16));g.drawString("Page "+(page+1)+" / "+count,64,1150);
                var jpeg=new ByteArrayOutputStream();if(!ImageIO.write(image,"jpeg",jpeg))throw new IOException("JPEG encoder unavailable");pages.add(jpeg.toByteArray());
            }
        }finally{g.dispose();}
        assemble(path,pages,1684,1190,842,595);
    }

    /** Writes rendered pages (all the same pixel size) as a PDF of {@code widthPt × heightPt} points per page. */
    static void pdfImages(Path path,List<BufferedImage> images,int widthPt,int heightPt)throws IOException {
        if(images.isEmpty())throw new IOException("A PDF needs at least one page");
        var pages=new ArrayList<byte[]>();
        for(var image:images){var jpeg=new ByteArrayOutputStream();if(!ImageIO.write(image,"jpeg",jpeg))throw new IOException("JPEG encoder unavailable");pages.add(jpeg.toByteArray());}
        int w=images.getFirst().getWidth(),h=images.getFirst().getHeight();
        atomic(path,p->assemble(p,pages,w,h,widthPt,heightPt));
    }

    private static void assemble(Path path,List<byte[]> pages,int widthPx,int heightPx,int widthPt,int heightPt)throws IOException {
        var objects=new ArrayList<byte[]>();objects.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));var kids=new StringBuilder();for(int i=0;i<pages.size();i++)kids.append(3+i*3).append(" 0 R ");objects.add(ascii("<< /Type /Pages /Count "+pages.size()+" /Kids ["+kids+"] >>"));
        for(int i=0;i<pages.size();i++){int pageId=3+i*3;objects.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "+widthPt+" "+heightPt+"] /Resources << /XObject << /Im "+(pageId+2)+" 0 R >> >> /Contents "+(pageId+1)+" 0 R >>"));objects.add(stream("",ascii("q "+widthPt+" 0 0 "+heightPt+" 0 0 cm /Im Do Q")));objects.add(stream("/Type /XObject /Subtype /Image /Width "+widthPx+" /Height "+heightPx+" /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode",pages.get(i)));}
        try(var out=new ByteArrayOutputStream()){out.write(ascii("%PDF-1.4\n"));var offsets=new ArrayList<Integer>();for(int i=0;i<objects.size();i++){offsets.add(out.size());out.write(ascii((i+1)+" 0 obj\n"));out.write(objects.get(i));out.write(ascii("\nendobj\n"));}int xref=out.size();out.write(ascii("xref\n0 "+(objects.size()+1)+"\n0000000000 65535 f \n"));for(int offset:offsets)out.write(ascii(String.format(Locale.ROOT,"%010d 00000 n \n",offset)));out.write(ascii("trailer << /Size "+(objects.size()+1)+" /Root 1 0 R >>\nstartxref\n"+xref+"\n%%EOF"));Files.write(path,out.toByteArray());}
    }
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static byte[] stream(String attributes,byte[] data)throws IOException{var out=new ByteArrayOutputStream();out.write(ascii("<< "+attributes+" /Length "+data.length+" >>\nstream\n"));out.write(data);out.write(ascii("\nendstream"));return out.toByteArray();}
}