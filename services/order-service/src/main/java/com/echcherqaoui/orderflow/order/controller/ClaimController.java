package com.echcherqaoui.orderflow.order.controller;

import com.echcherqaoui.orderflow.order.dto.response.ClaimedItemResponse;
import com.echcherqaoui.orderflow.order.service.ClaimService;
import jakarta.validation.constraints.Email;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("${api.base-path}/claims")
@RequiredArgsConstructor
public class ClaimController {

    private final ClaimService claimService;

    @GetMapping("/claims")
    public List<ClaimedItemResponse> claims(@RequestHeader("X-User-Id") @Email String userId) {
        return claimService.findByUser(userId);
    }
}
