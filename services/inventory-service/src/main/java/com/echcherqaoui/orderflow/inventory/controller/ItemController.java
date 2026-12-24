package com.echcherqaoui.orderflow.inventory.controller;

import com.echcherqaoui.orderflow.inventory.dto.response.CatalogItemResponse;
import com.echcherqaoui.orderflow.inventory.dto.response.OrderItemDto;
import com.echcherqaoui.orderflow.inventory.service.ItemService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.UUID;


@RestController
@RequestMapping("/api/v1/items")
@RequiredArgsConstructor
@Validated
public class ItemController {
    private final ItemService itemService;

    @GetMapping
    public PagedModel<CatalogItemResponse> itemList(@PageableDefault(size = 20, sort = "name") Pageable pageable) {
        return new PagedModel<>(itemService.findAll(pageable));
    }

    @GetMapping(params = "ids")
    public List<OrderItemDto> findByIds(@RequestParam("ids") @Size(max = 100) Set<UUID> ids) {
        return itemService.findByIds(ids);
    }
}