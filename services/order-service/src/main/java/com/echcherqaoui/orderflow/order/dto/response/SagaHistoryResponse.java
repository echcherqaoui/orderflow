package com.echcherqaoui.orderflow.order.dto.response;

import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.model.enums.SagaStepStatus;

import java.time.Instant;

public record SagaHistoryResponse(SagaStep step,
                                  SagaStepStatus status,
                                  Instant createdAt) {}