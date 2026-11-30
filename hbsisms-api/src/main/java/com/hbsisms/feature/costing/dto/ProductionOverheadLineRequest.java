package com.hbsisms.feature.costing.dto;

import com.hbsisms.feature.costing.ProductionOverheadCategory;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record ProductionOverheadLineRequest(
        @NotNull ProductionOverheadCategory category,
        @NotNull @DecimalMin(value = "0.01", message = "Số tiền phải > 0") BigDecimal amount,
        @Size(max = 255) String description) {}
