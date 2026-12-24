package com.npu.lms.controller;

import com.npu.lms.dto.CreatePurchaseOrderRequest;
import com.npu.lms.dto.PurchaseOrderDTO;
import com.npu.lms.service.PurchaseOrderService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * P2 采购与资产：采购订单（创建/验收/取消），仅限管理员/超级管理员。
 */
@RestController
@RequestMapping("/api/orders")
@PreAuthorize("hasAnyRole('ROLE_ADMIN', 'ROLE_SUPERADMIN')")
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;

    public PurchaseOrderController(PurchaseOrderService purchaseOrderService) {
        this.purchaseOrderService = purchaseOrderService;
    }

    @GetMapping
    public List<PurchaseOrderDTO> listOrders() {
        return purchaseOrderService.listOrders().stream().map(PurchaseOrderDTO::from).toList();
    }

    @PostMapping
    public ResponseEntity<PurchaseOrderDTO> createOrder(@RequestBody CreatePurchaseOrderRequest request) {
        return ResponseEntity.ok(PurchaseOrderDTO.from(purchaseOrderService.createOrder(request)));
    }

    @PostMapping("/{id}/receive")
    public ResponseEntity<PurchaseOrderDTO> receiveOrder(@PathVariable Long id) {
        return ResponseEntity.ok(PurchaseOrderDTO.from(purchaseOrderService.receiveOrder(id)));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<PurchaseOrderDTO> cancelOrder(@PathVariable Long id) {
        return ResponseEntity.ok(PurchaseOrderDTO.from(purchaseOrderService.cancelOrder(id)));
    }
}
