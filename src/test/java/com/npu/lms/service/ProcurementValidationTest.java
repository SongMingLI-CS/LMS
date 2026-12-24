package com.npu.lms.service;

import com.npu.lms.dto.CreatePurchaseOrderRequest;
import com.npu.lms.dto.PurchaseOrderItemRequest;
import com.npu.lms.entity.PurchaseOrder;
import com.npu.lms.entity.Supplier;
import com.npu.lms.repository.PurchaseOrderRepository;
import com.npu.lms.repository.SupplierRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProcurementValidationTest {
    private final PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
    private final SupplierRepository suppliers = mock(SupplierRepository.class);

    private final PurchaseOrderService service = new PurchaseOrderService(orders, suppliers, mock(InventoryIntakeService.class));

    @BeforeEach
    void setup() {
        when(suppliers.findById(1L)).thenReturn(Optional.of(new Supplier()));
        when(orders.save(any(PurchaseOrder.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private CreatePurchaseOrderRequest request(String title, int count, String price) {
        PurchaseOrderItemRequest line = new PurchaseOrderItemRequest();
        line.setIsbn("978-001");
        line.setTitle(title);
        line.setQuantity(count);
        line.setUnitPrice(price == null ? null : new BigDecimal(price));
        CreatePurchaseOrderRequest request = new CreatePurchaseOrderRequest();
        request.setSupplierId(1L);
        request.setItems(List.of(line));
        return request;
    }

    @Test
    void blankTitleAndBadQuantitiesAreRejectedBeforeSaving() {
        assertThatThrownBy(() -> service.createOrder(request(" ", 1, "1.00"))).isInstanceOf(IllegalArgumentException.class);
        for (int q : new int[]{-1, 0, Integer.MAX_VALUE}) {
            assertThatThrownBy(() -> service.createOrder(request("书", q, "1.00"))).isInstanceOf(IllegalArgumentException.class);
        }
        verify(orders, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "123.456", "100000000.00", "1E100000"})
    void refusesInvalidUnitPrice(String price) {
        assertThatThrownBy(() -> service.createOrder(request("书", 1, price))).isInstanceOf(IllegalArgumentException.class);
        verify(orders, never()).save(any());
    }

    @Test
    void rejectsOrderTotalBeyondDecimalTwelveTwo() {
        assertThatThrownBy(() -> service.createOrder(request("书", 101, "99999999.99")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(orders, never()).save(any());
    }

    @Test
    void missingPriceDoesNotPretendToBeZero() {
        assertThat(service.createOrder(request("书", 1, null)).getTotalAmount()).isNull();
    }
}
