package com.echcherqaoui.orderflow.inventory.controller;

import com.echcherqaoui.orderflow.inventory.model.Item;
import com.echcherqaoui.orderflow.inventory.repository.InventoryReservationRepository;
import com.echcherqaoui.orderflow.inventory.repository.ItemRepository;
import com.echcherqaoui.orderflow.inventory.repository.ProcessedEventRepository;
import com.echcherqaoui.orderflow.inventory.support.WithPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ItemControllerIT implements WithPostgres {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private InventoryReservationRepository reservationRepository;

    @Autowired
    private ProcessedEventRepository processedEventRepository;

    @BeforeEach
    void setUp() {
        reservationRepository.deleteAllInBatch();
        processedEventRepository.deleteAllInBatch();
        itemRepository.deleteAllInBatch();
    }
    @Test
    @DisplayName("GET /api/v1/items uses default pageable (size=20, sort=name) and returns PagedModel")
    void itemList_defaultPageable_returnsSortedItems() throws Exception {
        UUID betaId = UUID.randomUUID();
        UUID alphaId = UUID.randomUUID();

        itemRepository.saveAndFlush(
              new Item()
                    .setId(betaId)
                    .setName("beta-item")
                    .setPriceCents(2500L)
                    .setTotalEarlyAccessUnits(20)
                    .setRemainingUnits(0)
        );
        itemRepository.saveAndFlush(
              new Item()
                    .setId(alphaId)
                    .setName("alpha-item")
                    .setPriceCents(1500L)
                    .setTotalEarlyAccessUnits(10)
                    .setRemainingUnits(10)
        );

        mockMvc.perform(get("/api/v1/items"))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
              .andExpect(jsonPath("$.content.length()").value(2))
              .andExpect(jsonPath("$.content[0].id").value(alphaId.toString()))
              .andExpect(jsonPath("$.content[0].name").value("alpha-item"))
              .andExpect(jsonPath("$.content[0].priceCents").value(1500))
              .andExpect(jsonPath("$.content[0].available").value(true))
              .andExpect(jsonPath("$.content[1].id").value(betaId.toString()))
              .andExpect(jsonPath("$.content[1].name").value("beta-item"))
              .andExpect(jsonPath("$.content[1].priceCents").value(2500))
              .andExpect(jsonPath("$.content[1].available").value(false))
              .andExpect(jsonPath("$.page.size").value(20))
              .andExpect(jsonPath("$.page.totalElements").value(2))
              .andExpect(jsonPath("$.page.number").value(0));
    }

    @Test
    @DisplayName("GET /api/v1/items respects custom page, size, and sort query params")
    void itemList_customPageable_returnsRequestedSlice() throws Exception {
        itemRepository.saveAndFlush(
              new Item()
                    .setId(UUID.randomUUID())
                    .setName("item-1")
                    .setPriceCents(1000L)
                    .setTotalEarlyAccessUnits(10)
                    .setRemainingUnits(10)
        );
        itemRepository.saveAndFlush(
              new Item()
                    .setId(UUID.randomUUID())
                    .setName("item-2")
                    .setPriceCents(2000L)
                    .setTotalEarlyAccessUnits(10)
                    .setRemainingUnits(10)
        );
        itemRepository.saveAndFlush(
              new Item()
                    .setId(UUID.randomUUID())
                    .setName("item-3")
                    .setPriceCents(3000L)
                    .setTotalEarlyAccessUnits(10)
                    .setRemainingUnits(10)
        );

        mockMvc.perform(get("/api/v1/items")
                    .param("page", "1")
                    .param("size", "1")
                    .param("sort", "name,desc"))
              .andExpect(status().isOk())
              .andExpect(jsonPath("$.content.length()").value(1))
              .andExpect(jsonPath("$.content[0].name").value("item-2"))
              .andExpect(jsonPath("$.page.size").value(1))
              .andExpect(jsonPath("$.page.totalElements").value(3))
              .andExpect(jsonPath("$.page.number").value(1));
    }

}