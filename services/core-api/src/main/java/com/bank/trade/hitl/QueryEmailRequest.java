package com.bank.trade.hitl;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record QueryEmailRequest(
        @NotBlank @Email String recipientAddress,
        @NotBlank String subject,
        @NotBlank String body
) {
}
