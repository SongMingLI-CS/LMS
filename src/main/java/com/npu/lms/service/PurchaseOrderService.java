package com.npu.lms.service;

import com.npu.lms.dto.CreatePurchaseOrderRequest;
import com.npu.lms.dto.PurchaseOrderItemRequest;
import com.npu.lms.entity.PurchaseOrder;
import com.npu.lms.entity.PurchaseOrderItem;
import com.npu.lms.entity.Supplier;
import com.npu.lms.exception.CirculationConflictException;
import com.npu.lms.repository.PurchaseOrderRepository;
import com.npu.lms.repository.SupplierRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static com.npu.lms.service.InventoryRules.*;

@Service
public class PurchaseOrderService {
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");
    private final PurchaseOrderRepository orders;
    private final SupplierRepository suppliers;
    private final InventoryIntakeService intake;

    public PurchaseOrderService(PurchaseOrderRepository orders, SupplierRepository suppliers,
                                InventoryIntakeService intake) {
        this.orders = orders;
        this.suppliers = suppliers;
        this.intake = intake;
    }

    @Transactional
    public Supplier createSupplier(Supplier supplier) {
        if (supplier == null || supplier.getId() != null) {
            throw new IllegalArgumentException("新供应商不能指定主键");
        }
        supplier.setName(required(supplier.getName(), "供应商名称"));
        if (suppliers.findByName(supplier.getName()).isPresent()) {
            throw new CirculationConflictException("供应商已存在");
        }
        return suppliers.save(supplier);
    }

    public List<Supplier> listSuppliers() {
        return suppliers.findAll();
    }

    @Transactional
    public PurchaseOrder createOrder(CreatePurchaseOrderRequest request) {
        if (request == null || request.getSupplierId() == null || request.getSupplierId() <= 0) {
            throw new IllegalArgumentException("请选择供应商");
        }
        checkSize(request.getItems());
        PurchaseOrder order = new PurchaseOrder();
        order.setOrderNo(generateOrderNo());
        order.setOrderDate(LocalDate.now());
        order.setStatus(PurchaseOrder.STATUS_DRAFT);
        order.setRemark(request.getRemark());

        for (PurchaseOrderItemRequest entry : request.getItems()) {
            if (entry == null) {
                throw new IllegalArgumentException("订单明细不能为空");
            }
            PurchaseOrderItem line = new PurchaseOrderItem();
            line.setPurchaseOrder(order);
            line.setIsbn(required(entry.getIsbn(), "ISBN"));
            line.setTitle(required(entry.getTitle(), "书名"));
            line.setQuantity(entry.getQuantity());
            line.setUnitPrice(entry.getUnitPrice());
            order.getItems().add(line);
        }
        order.setTotalAmount(validateAndTotal(order.getItems()));
        order.setSupplier(suppliers.findById(request.getSupplierId())
                .orElseThrow(() -> new IllegalArgumentException("未找到供应商")));
        return orders.save(order);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseOrder receiveOrder(Long orderId) {
        PurchaseOrder order = lockDraft(orderId);
        BigDecimal total = validateAndTotal(order.getItems());
        Map<String, List<PurchaseOrderItem>> grouped = new TreeMap<>(ISBN_ORDER);
        for (PurchaseOrderItem line : order.getItems()) {
            if (line.getId() == null) {
                throw new CirculationConflictException("采购明细缺少来源编号");
            }
            grouped.computeIfAbsent(line.getIsbn().strip(), key -> new ArrayList<>()).add(line);
        }
        for (var entry : grouped.entrySet()) {
            List<PurchaseOrderItem> lines = entry.getValue();
            lines.sort(Comparator.comparing(PurchaseOrderItem::getId));
            intake.receive(entry.getKey(), lines, order.getSupplier().getName());
        }
        order.setTotalAmount(total);
        order.setStatus(PurchaseOrder.STATUS_RECEIVED);
        return order;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseOrder cancelOrder(Long orderId) {
        PurchaseOrder order = lockDraft(orderId);
        order.getItems().size(); // 在事务内读取回执明细，控制器不依赖 OpenEntityManagerInView。
        order.setStatus(PurchaseOrder.STATUS_CANCELLED);
        return order;
    }

    @Transactional(readOnly = true)
    public List<PurchaseOrder> listOrders() {
        return orders.findAll();
    }

    private PurchaseOrder lockDraft(Long orderId) {
        PurchaseOrder order = orders.lockById(orderId)
                .orElseThrow(() -> new CirculationConflictException("未找到订单"));
        if (!PurchaseOrder.STATUS_DRAFT.equals(order.getStatus())) {
            throw new CirculationConflictException("订单已处理，请刷新后核对");
        }
        return order;
    }

    private static void checkSize(List<?> lines) {
        if (lines == null || lines.isEmpty() || lines.size() > MAX_LINES) {
            throw new IllegalArgumentException("订单须包含 1 至 " + MAX_LINES + " 条明细");
        }
    }

    /** 验收时再次核验，避免缺少校验的早期草稿绕开入库数量和金额约束。 */
    private static BigDecimal validateAndTotal(List<PurchaseOrderItem> lines) {
        checkSize(lines);
        BigDecimal total = BigDecimal.ZERO;
        int count = 0;
        boolean complete = true;
        for (PurchaseOrderItem line : lines) {
            required(line.getIsbn(), "ISBN");
            required(line.getTitle(), "书名");
            if (line.getQuantity() <= 0 || line.getQuantity() > MAX_COPIES - count) {
                throw new IllegalArgumentException("每行须为正整数，整单不超过 " + MAX_COPIES + " 册");
            }
            count += line.getQuantity();
            BigDecimal price = line.getUnitPrice();
            validatePrice(price);
            if (price == null) {
                complete = false;
            } else {
                total = total.add(price.multiply(BigDecimal.valueOf(line.getQuantity())));
                if (total.compareTo(MAX_AMOUNT) > 0) {
                    throw new IllegalArgumentException("订单总金额超出上限");
                }
            }
        }
        return complete ? total : null;
    }

    private String generateOrderNo() {
        return "PO" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase(java.util.Locale.ROOT);
    }
}
