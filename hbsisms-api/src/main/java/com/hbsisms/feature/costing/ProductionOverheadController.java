package com.hbsisms.feature.costing;

import com.hbsisms.feature.costing.dto.ProductionOverheadMonthResponse;
import com.hbsisms.feature.costing.dto.UpsertProductionOverheadRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/production-overheads")
@PreAuthorize("hasAnyAuthority('inventory', 'admin', 'reports')")
public class ProductionOverheadController {

    private final ProductionOverheadService productionOverheadService;

    public ProductionOverheadController(ProductionOverheadService productionOverheadService) {
        this.productionOverheadService = productionOverheadService;
    }

    @GetMapping
    public List<ProductionOverheadMonthResponse> list() {
        return productionOverheadService.list();
    }

    @GetMapping("/{yearMonth}")
    public ProductionOverheadMonthResponse get(@PathVariable String yearMonth) {
        return productionOverheadService.get(yearMonth);
    }

    @PutMapping("/{yearMonth}")
    @PreAuthorize("hasAnyAuthority('admin', 'approve')")
    public ProductionOverheadMonthResponse upsert(
            @PathVariable String yearMonth, @Valid @RequestBody UpsertProductionOverheadRequest request) {
        return productionOverheadService.upsert(yearMonth, request);
    }

    @DeleteMapping("/{yearMonth}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyAuthority('admin', 'approve')")
    public void delete(@PathVariable String yearMonth) {
        productionOverheadService.delete(yearMonth);
    }
}
