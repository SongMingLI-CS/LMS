package com.npu.lms.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.npu.lms.dto.BookWriteRequest;
import com.npu.lms.dto.PurchaseOrderItemRequest;
import com.npu.lms.entity.PurchaseOrder;
import com.npu.lms.entity.PurchaseOrderItem;
import com.npu.lms.entity.Supplier;
import com.npu.lms.service.PurchaseOrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class InventoryHttpContractTest {
    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();

    @Test
    void bookCreationDerivesAvailabilityAndRejectsInjectedIdentityOrConflictingCounts() throws IOException {
        var result = mapper.readValue("{\"stock\":3}", BookWriteRequest.class).toNewBook();
        assertThat(result.getAvailable()).isEqualTo(3);
        for (String data : List.of("{\"id\":42,\"stock\":3}", "{\"version\":0,\"stock\":3}",
                "{\"stock\":3,\"available\":0}", "{\"stock\":3,\"available\":4}", "{}")) {
            assertThatThrownBy(() -> mapper.readValue(data, BookWriteRequest.class).toNewBook())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "true", "2147483648", "\"not-a-number\""})
    void jsonNeverTruncatesBookOrOrderQuantity(String input) {
        assertThatThrownBy(() -> mapper.readValue("{\"stock\":" + input + "}", BookWriteRequest.class))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> mapper.readValue("{\"quantity\":" + input + "}", PurchaseOrderItemRequest.class))
                .isInstanceOf(IOException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "0.5", "true", "9223372036854775808", "\"abc\""})
    void revisionAndIdCannotBeRoundedOrTruncated(String value) {
        for (String property : List.of("id", "version")) {
            String body = "{\"" + property + "\":" + value + "}";
            assertThatThrownBy(() -> mapper.readValue(body, BookWriteRequest.class)).isInstanceOf(IOException.class);
        }
    }

    @Test
    void aHistoricalStatusIsAlwaysLabelledAsACatalogSnapshot() {
        var item = new com.npu.lms.entity.BookItem();
        item.setStatus("borrowed");
        assertThat(mapper.valueToTree(item).path("verificationState").asText()).isEqualTo("catalog_snapshot");
    }

    @Test
    void listCreateReceiveAndCancelHaveFiniteOrderAndSupplierShapes() {
        var service = mock(PurchaseOrderService.class);
        var controller = new PurchaseOrderController(service);
        var order = new PurchaseOrder();
        var supplier = new Supplier();
        supplier.setId(11L);
        supplier.setName("书商");
        supplier.setEmail("internal@example.invalid");
        order.setId(1L);
        order.setSupplier(supplier);
        order.setTotalAmount(BigDecimal.ZERO);
        for (long id : new long[]{2, 3}) {
            var line = new PurchaseOrderItem();
            line.setId(id);
            line.setIsbn("ISBN" + id);
            line.setTitle("书名");
            line.setPurchaseOrder(order);
            line.setQuantity(1);
            order.getItems().add(line);
        }
        when(service.createOrder(any())).thenReturn(order);
        when(service.receiveOrder(1L)).thenReturn(order);
        when(service.cancelOrder(1L)).thenReturn(order);
        when(service.listOrders()).thenReturn(List.of(order));
        for (var receipt : List.of(controller.createOrder(new com.npu.lms.dto.CreatePurchaseOrderRequest()).getBody(),
                controller.receiveOrder(1L).getBody(), controller.cancelOrder(1L).getBody(),
                controller.listOrders().get(0))) {
            var json = mapper.valueToTree(receipt);
            assertThat(json.get("supplier").size()).isEqualTo(2);
            assertThat(json.get("items").size()).isEqualTo(2);
            assertThat(json.get("items").get(0).size()).isEqualTo(5);
            assertThat(json.get("amountComplete").booleanValue()).isFalse();
            assertThat(json.get("totalAmount").isNull()).isTrue();
            assertThat(json.toString()).doesNotContain("purchaseOrder", "contactPerson", "phone", "email", "example.invalid");
        }
    }
}
