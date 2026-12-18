package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.dto.response.ClaimedItemResponse;
import com.echcherqaoui.orderflow.order.exception.domain.ItemsAlreadyClaimedException;
import com.echcherqaoui.orderflow.order.model.enums.ClaimState;
import com.echcherqaoui.orderflow.order.repository.OrderItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClaimService {
    private final OrderItemRepository orderItemRepository;

    public void assertNoneClaimed(String userId, List<UUID> itemIds) {
        List<UUID> taken = orderItemRepository.findClaimedItemIds(userId, itemIds, ClaimState.RELEASED);

        if (!taken.isEmpty()) throw new ItemsAlreadyClaimedException(taken);
    }

    @Transactional(readOnly = true)
    public List<ClaimedItemResponse> findByUser(String userId) {
        return orderItemRepository.findClaims(userId, ClaimState.RELEASED);
    }
}