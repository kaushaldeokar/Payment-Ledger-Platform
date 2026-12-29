package com.fintech.paymentledger.reconciliation.domain;

public enum DiscrepancyType {
    CAPTURED_NOT_POSTED,
    ORPHAN_LEDGER_POSTING,
    AMOUNT_MISMATCH,
    REFUND_EXCEEDS_CAPTURE,
    PSP_MISMATCH
}

