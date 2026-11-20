package com.regulon.desktop;
import javafx.scene.Node;
import javafx.scene.layout.HBox;
import javafx.stage.FileChooser;
import java.util.List;
import java.util.function.Supplier;

final class ExportActions {
    private ExportActions() { }
    static Node buttons(RegulonDesktop app,String title,Supplier<List<List<String>>> values) {
        return new HBox(8,RegulonDesktop.button("Export PDF","secondary",()->save(app,title,values,true)),RegulonDesktop.button("Export Excel","secondary",()->save(app,title,values,false)));
    }
    private static void save(RegulonDesktop app,String title,Supplier<List<List<String>>> values,boolean pdf) {
        var picker=new FileChooser();picker.setTitle("Export "+title);picker.setInitialFileName(title.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+","-")+(pdf?".pdf":".xlsx"));
        picker.getExtensionFilters().add(new FileChooser.ExtensionFilter(pdf?"PDF report":"Excel workbook",pdf?"*.pdf":"*.xlsx"));var file=picker.showSaveDialog(app.window());if(file==null)return;
        var snapshot=values.get().stream().map(List::copyOf).toList();
        app.run(()->{
            if(pdf){
                var settings=app.backend().settings().get(app.session());
                String header=settings.companyName()+" / "+settings.reportHeader()+" ("+title+")";
                String subtitle=settings.companyContact().isBlank()?"Currency: "+settings.currencyCode():settings.companyContact()+" · Currency: "+settings.currencyCode();
                ReportExport.pdf(file.toPath(),header,subtitle,snapshot);
            } else {
                ReportExport.xlsx(file.toPath(),snapshot);
            }
            return true;
        },ignored->app.showNotice("Report exported: "+file.getName()));
    }
}