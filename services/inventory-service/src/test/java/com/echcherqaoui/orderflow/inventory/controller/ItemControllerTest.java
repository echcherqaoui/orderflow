package com.echcherqaoui.orderflow.inventory.controller;

import com.echcherqaoui.orderflow.inventory.dto.response.CatalogItemResponse;
import com.echcherqaoui.orderflow.inventory.service.ItemService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@ExtendWith(MockitoExtension.class)
class ItemControllerTest {

    @Mock
    private ItemService itemService;

    @InjectMocks
    private ItemController itemController;

    @Captor
    private ArgumentCaptor<Pageable> pageableCaptor;

    @Test
    @DisplayName("itemList delegates to ItemService and wraps page in PagedModel")
    void itemList_returnsPagedModel() {
        Pageable pageable = PageRequest.of(0, 20, Sort.by("name").ascending());
        CatalogItemResponse item = new CatalogItemResponse(UUID.randomUUID(), "item-a", 1500L, true);
        Page<CatalogItemResponse> page = new PageImpl<>(List.of(item), pageable, 1);

        given(itemService.findAll(pageable)).willReturn(page);

        PagedModel<CatalogItemResponse> result = itemController.itemList(pageable);

        then(itemService).should().findAll(pageableCaptor.capture());
        assertThat(pageableCaptor.getValue()).isEqualTo(pageable);
        assertThat(result.getContent()).containsExactly(item);
        assertThat(result.getMetadata().totalElements()).isEqualTo(1);
        assertThat(result.getMetadata().size()).isEqualTo(20);
        assertThat(result.getMetadata().number()).isEqualTo(0);

        verifyNoMoreInteractions(itemService);
    }
}