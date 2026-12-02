package com.echcherqaoui.orderflow.inventory.controller;

import com.echcherqaoui.orderflow.inventory.dto.response.CatalogItemResponse;
import com.echcherqaoui.orderflow.inventory.service.ItemService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


@RestController
@RequestMapping("/api/v1/items")
@RequiredArgsConstructor
public class ItemController {
    private final ItemService itemService;

    @GetMapping
    public PagedModel<CatalogItemResponse> itemList(@PageableDefault(size = 20, sort = "name") Pageable pageable) {
        return new PagedModel<>(itemService.findAll(pageable));
    }
}