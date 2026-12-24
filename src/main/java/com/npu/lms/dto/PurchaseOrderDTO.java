package com.npu.lms.dto;

import com.npu.lms.entity.PurchaseOrder;
import com.npu.lms.entity.PurchaseOrderItem;
import com.npu.lms.entity.Supplier;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 单向采购回执，明细不引用订单，供应商不展示联系方式。 */
public record PurchaseOrderDTO(Long id, String orderNo, SupplierRef supplier, LocalDate orderDate,
                               String status, BigDecimal totalAmount, boolean amountComplete,
                               String remark, List<Line> items) {
    public record SupplierRef(Long id, String name) { }

    public record Line(Long id, String isbn, String title, int quantity, BigDecimal unitPrice) {
        private static Line from(PurchaseOrderItem item) {
            return new Line(item.getId(), item.getIsbn(), item.getTitle(), item.getQuantity(), item.getUnitPrice());
        }
    }

    public static PurchaseOrderDTO from(PurchaseOrder order) {
        Supplier seller = order.getSupplier();
        List<Line> lines = order.getItems().stream().map(Line::from).toList();
        boolean complete = order.getTotalAmount() != null && !lines.isEmpty()
                && lines.stream().allMatch(line -> line.unitPrice() != null);
        return new PurchaseOrderDTO(order.getId(), order.getOrderNo(), new SupplierRef(seller.getId(), seller.getName()),
                order.getOrderDate(), order.getStatus(), complete ? order.getTotalAmount() : null, complete,
                order.getRemark(), lines);
    }
}
