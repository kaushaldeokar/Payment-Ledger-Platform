package com.fintech.paymentledger.ledger.domain;

public enum AccountType {
    /** What the platform owes/holds for a merchant. Never allowed to go negative. */
    MERCHANT_RECEIVABLE,
    /** Contra account representing funds in flight with the PSP / customers. May be negative. */
    PSP_CLEARING
}

