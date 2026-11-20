package com.regulon.settings.domain;

import com.regulon.inventory.domain.MaterialUnit;

public record SystemSettings(
        String companyName,
        String companyContact,
        String reportHeader,
        String currencyCode,
        MaterialUnit defaultMaterialUnit,
        long defaultLowStockThreshold,
        int defaultProductionLeadDays,
        String orderPrefix,
        String purchasePrefix,
        String productionPrefix,
        String cuttingPrefix,
        String sewingPrefix,
        String qualityPrefix,
        String shipmentPrefix,
        String transferPrefix,
        String returnPrefix,
        String subcontractPrefix,
        Long updatedBy,
        String updatedAt) {

    public String prefixFor(DocumentType type) {
        return switch (type) {
            case CUSTOMER_ORDER -> orderPrefix;
            case PURCHASE_ORDER -> purchasePrefix;
            case PRODUCTION_ORDER -> productionPrefix;
            case CUTTING_BATCH -> cuttingPrefix;
            case SEWING_RECORD -> sewingPrefix;
            case QUALITY_INSPECTION -> qualityPrefix;
            case SHIPMENT -> shipmentPrefix;
            case WAREHOUSE_TRANSFER -> transferPrefix;
            case CUSTOMER_RETURN -> returnPrefix;
            case SUBCONTRACT_JOB -> subcontractPrefix;
        };
    }
}
