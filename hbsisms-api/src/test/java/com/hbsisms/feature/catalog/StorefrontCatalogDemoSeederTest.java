package com.hbsisms.feature.catalog;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.inventory.LocationRepository;
import com.hbsisms.feature.inventory.LotRepository;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.inventory.WarehouseRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class StorefrontCatalogDemoSeederTest {

    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ProductVariantRepository productVariantRepository;
    @Mock
    private VolumeTierRepository volumeTierRepository;
    @Mock
    private WarehouseRepository warehouseRepository;
    @Mock
    private LocationRepository locationRepository;
    @Mock
    private LotRepository lotRepository;
    @Mock
    private StockRepository stockRepository;

    private StorefrontCatalogDemoSeeder seeder;

    @BeforeEach
    void setUp() {
        seeder = new StorefrontCatalogDemoSeeder(
                categoryRepository,
                productRepository,
                productVariantRepository,
                volumeTierRepository,
                warehouseRepository,
                locationRepository,
                lotRepository,
                stockRepository);
    }

    @Test
    void removeRetiredDemoCategories_emptyCategory_isDeleted() {
        Category ca = category(34L, "CAT-CA");
        when(categoryRepository.findByCodeIgnoreCase("CAT-CA")).thenReturn(Optional.of(ca));
        when(categoryRepository.findByCodeIgnoreCase("CAT-MUC")).thenReturn(Optional.empty());
        when(categoryRepository.findByCodeIgnoreCase("CAT-CHEBIEN")).thenReturn(Optional.empty());
        when(productRepository.existsByCategory_Id(34L)).thenReturn(false);
        when(categoryRepository.existsByParent_Id(34L)).thenReturn(false);

        seeder.removeRetiredDemoCategories();

        verify(categoryRepository).delete(ca);
    }

    @Test
    void removeRetiredDemoCategories_categoryWithProductsOrChildren_isKept() {
        Category muc = category(35L, "CAT-MUC");
        Category che = category(36L, "CAT-CHEBIEN");
        when(categoryRepository.findByCodeIgnoreCase("CAT-CA")).thenReturn(Optional.empty());
        when(categoryRepository.findByCodeIgnoreCase("CAT-MUC")).thenReturn(Optional.of(muc));
        when(categoryRepository.findByCodeIgnoreCase("CAT-CHEBIEN")).thenReturn(Optional.of(che));
        when(productRepository.existsByCategory_Id(35L)).thenReturn(true);
        when(productRepository.existsByCategory_Id(36L)).thenReturn(false);
        when(categoryRepository.existsByParent_Id(36L)).thenReturn(true);

        seeder.removeRetiredDemoCategories();

        verify(categoryRepository, never()).delete(any(Category.class));
    }

    @Test
    void removeRetiredDemoCategories_noneExist_deletesNothing() {
        when(categoryRepository.findByCodeIgnoreCase(any())).thenReturn(Optional.empty());

        seeder.removeRetiredDemoCategories();

        verify(categoryRepository, never()).delete(any(Category.class));
    }

    @Test
    void removeRetiredDemoProduct_unusedDraft_isDeleted() {
        Product draft = product(21L, "DRAFT-01");
        when(productRepository.findByCodeIgnoreCase("DRAFT-01")).thenReturn(Optional.of(draft));
        when(productRepository.countUsages(21L)).thenReturn(0L);

        seeder.removeRetiredDemoProduct();

        verify(productRepository).delete(draft);
    }

    @Test
    void removeRetiredDemoProduct_usedDraft_isKept() {
        Product draft = product(21L, "DRAFT-01");
        when(productRepository.findByCodeIgnoreCase("DRAFT-01")).thenReturn(Optional.of(draft));
        when(productRepository.countUsages(21L)).thenReturn(2L);

        seeder.removeRetiredDemoProduct();

        verify(productRepository, never()).delete(any(Product.class));
    }

    @Test
    void removeRetiredDemoProduct_missing_deletesNothing() {
        when(productRepository.findByCodeIgnoreCase("DRAFT-01")).thenReturn(Optional.empty());

        seeder.removeRetiredDemoProduct();

        verify(productRepository, never()).delete(any(Product.class));
    }

    private static Product product(Long id, String code) {
        Product product = new Product();
        ReflectionTestUtils.setField(product, "id", id);
        product.setCode(code);
        return product;
    }

    private static Category category(Long id, String code) {
        Category category = new Category();
        ReflectionTestUtils.setField(category, "id", id);
        category.setCode(code);
        return category;
    }
}
