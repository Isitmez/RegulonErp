package com.regulon.transfers.domain;

/** {@code CANCELLED} is derived from {@code transfer_cancellations}; the stored status column never holds it. */
public enum TransferStatus { DRAFT, IN_TRANSIT, RECEIVED, CANCELLED }
