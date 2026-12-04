package com.echcherqaoui.orderflow.inventory.service;

import com.echcherqaoui.orderflow.inventory.dto.response.CatalogItemResponse;
import com.echcherqaoui.orderflow.inventory.messaging.outbox.OutboxWriter;
import com.echcherqaoui.orderflow.inventory.model.Item;
import com.echcherqaoui.orderflow.inventory.model.ProcessedEvent;
import com.echcherqaoui.orderflow.inventory.repository.ItemRepository;
import com.echcherqaoui.orderflow.inventory.repository.ProcessedEventRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ItemServiceTest {

    @Mock
    private ItemRepository itemRepository;

    @Mock
    private ProcessedEventRepository processedEventRepository;

    @Mock
    private OutboxWriter outboxWriter;

    @InjectMocks
    private ItemService itemService;

    @Captor
    private ArgumentCaptor<Item> itemCaptor;

    @Captor
    private ArgumentCaptor<ProcessedEvent> processedEventCaptor;

    @Nested
    @DisplayName("provisionStock tests")
    class ProvisionStockTests {

        @Test
        @DisplayName("provisionStock with zero or negative quantity throws IllegalArgumentException")
        void provisionStock_invalidQuantity_throwsException() {
            UUID messageId = UUID.randomUUID();
            String itemName = "item-1";
            UUID itemId = UUID.randomUUID();
            long priceCents = 1000L;

            assertThatThrownBy(() -> itemService.provisionStock(messageId,itemId, itemName, priceCents, 0))
                  .isInstanceOf(IllegalArgumentException.class)
                  .hasMessageContaining("quantity must be positive");

            assertThatThrownBy(() -> itemService.provisionStock(messageId,itemId, itemName, priceCents, -5))
                  .isInstanceOf(IllegalArgumentException.class)
                  .hasMessageContaining("quantity must be positive");

            verifyNoInteractions(processedEventRepository, itemRepository, outboxWriter);
        }

        @Test
        @DisplayName("provisionStock with non-existent item creates new item and publishes provisioned event")
        void provisionStock_newItem_success() {
            UUID messageId = UUID.randomUUID();
            String itemName = "new-item";
            UUID itemId = UUID.randomUUID();
            long priceCents = 1500L;
            int quantity = 10;

            when(itemRepository.findByIdForUpdate(itemId)).thenReturn(Optional.empty());

            itemService.provisionStock(messageId,itemId, itemName, priceCents, quantity);

            verify(processedEventRepository).saveAndFlush(processedEventCaptor.capture());
            assertThat(processedEventCaptor.getValue().getEventId()).isEqualTo(messageId);

            verify(itemRepository).findByIdForUpdate(itemId);
            verify(itemRepository).save(itemCaptor.capture());

            Item savedItem = itemCaptor.getValue();
            assertThat(savedItem.getName()).isEqualTo(itemName);
            assertThat(savedItem.getPriceCents()).isEqualTo(priceCents);
            assertThat(savedItem.getTotalEarlyAccessUnits()).isEqualTo(quantity);
            assertThat(savedItem.getRemainingUnits()).isEqualTo(quantity);

            verify(outboxWriter).publishStockProvisionedEvent(messageId.toString(), itemName, quantity);
            verifyNoMoreInteractions(processedEventRepository, itemRepository, outboxWriter);
        }

        @Test
        @DisplayName("provisionStock with existing item and matching price increments stock and publishes provisioned event")
        void provisionStock_existingItemMatchingPrice_success() {
            UUID messageId = UUID.randomUUID();
            String itemName = "existing-item";
            UUID itemId = UUID.randomUUID();
            long priceCents = 2000L;
            int quantity = 5;

            Item existingItem = new Item()
                  .setId(UUID.randomUUID())
                  .setName(itemName)
                  .setPriceCents(priceCents)
                  .setTotalEarlyAccessUnits(20)
                  .setRemainingUnits(15);

            when(itemRepository.findByIdForUpdate(itemId)).thenReturn(Optional.of(existingItem));

            itemService.provisionStock(messageId, itemId, itemName, priceCents, quantity);

            verify(processedEventRepository).saveAndFlush(any(ProcessedEvent.class));
            verify(itemRepository).findByIdForUpdate(itemId);
            verify(itemRepository).save(itemCaptor.capture());

            Item savedItem = itemCaptor.getValue();
            assertThat(savedItem.getTotalEarlyAccessUnits()).isEqualTo(25);
            assertThat(savedItem.getRemainingUnits()).isEqualTo(20);

            verify(outboxWriter).publishStockProvisionedEvent(messageId.toString(), itemName, quantity);
            verifyNoMoreInteractions(processedEventRepository, itemRepository, outboxWriter);
        }

        @Test
        @DisplayName("provisionStock with price mismatch rejects provision and publishes rejection event")
        void provisionStock_priceMismatch_rejectsAndPublishesRejection() {
            UUID messageId = UUID.randomUUID();
            String itemName = "existing-item";
            UUID itemId = UUID.randomUUID();
            long existingPrice = 2000L;
            long incomingPrice = 2500L;
            int quantity = 5;

            Item existingItem = new Item()
                  .setId(UUID.randomUUID())
                  .setName(itemName)
                  .setPriceCents(existingPrice)
                  .setTotalEarlyAccessUnits(20)
                  .setRemainingUnits(15);

            when(itemRepository.findByIdForUpdate(itemId)).thenReturn(Optional.of(existingItem));

            itemService.provisionStock(messageId, itemId, itemName, incomingPrice, quantity);

            verify(processedEventRepository).saveAndFlush(any(ProcessedEvent.class));
            verify(itemRepository).findByIdForUpdate(itemId);
            verify(outboxWriter).publishStockProvisionRejectedEvent(messageId.toString(), itemName, "PRICE_MISMATCH");

            verifyNoMoreInteractions(processedEventRepository, itemRepository, outboxWriter);
        }
    }

    @Nested
    @DisplayName("findAll tests")
    class FindAllTests {

        @Test
        @DisplayName("findAll maps paged items to CatalogItemResponse")
        void findAll_returnsMappedPage() {
            Pageable pageable = PageRequest.of(0, 2, Sort.by("name").ascending());

            Item firstItem = new Item()
                  .setId(UUID.randomUUID())
                  .setName("item-a")
                  .setPriceCents(1000L)
                  .setTotalEarlyAccessUnits(10)
                  .setRemainingUnits(8);

            Item secondItem = new Item()
                  .setId(UUID.randomUUID())
                  .setName("item-b")
                  .setPriceCents(2500L)
                  .setTotalEarlyAccessUnits(20)
                  .setRemainingUnits(20);

            Page<Item> itemPage = new PageImpl<>(List.of(firstItem, secondItem), pageable, 2);
            when(itemRepository.findAll(pageable)).thenReturn(itemPage);

            Page<CatalogItemResponse> result = itemService.findAll(pageable);

            assertThat(result.getTotalElements()).isEqualTo(2);
            assertThat(result.getNumber()).isEqualTo(0);
            assertThat(result.getSize()).isEqualTo(2);
            assertThat(result.getContent())
                  .extracting(CatalogItemResponse::id, CatalogItemResponse::name, CatalogItemResponse::priceCents)
                  .containsExactly(
                        tuple(firstItem.getId(), "item-a", 1000L),
                        tuple(secondItem.getId(), "item-b", 2500L)
                  );

            verify(itemRepository).findAll(pageable);
            verifyNoMoreInteractions(itemRepository, processedEventRepository, outboxWriter);
        }

        @Test
        @DisplayName("findAll returns empty page when no items exist")
        void findAll_emptyPage_returnsEmpty() {
            Pageable pageable = PageRequest.of(0, 10);
            when(itemRepository.findAll(pageable)).thenReturn(Page.empty(pageable));

            Page<CatalogItemResponse> result = itemService.findAll(pageable);

            assertThat(result).isEmpty();
            assertThat(result.getTotalElements()).isZero();
            verify(itemRepository).findAll(pageable);
            verifyNoMoreInteractions(itemRepository, processedEventRepository, outboxWriter);
        }
    }
}