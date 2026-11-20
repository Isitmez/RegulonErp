package com.regulon.settings.domain;

import com.regulon.inventory.domain.MaterialUnit;

public record SystemSettingsInput(
        String companyName,
        String companyContact,
        String reportHeader,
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
        String subcontractPrefix) {
}
