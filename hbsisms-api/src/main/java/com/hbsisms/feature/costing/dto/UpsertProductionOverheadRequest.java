package com.hbsisms.feature.costing.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record UpsertProductionOverheadRequest(
        @Size(max = 500) String note,
        @NotNull @Valid List<ProductionOverheadLineRequest> lines) {}
