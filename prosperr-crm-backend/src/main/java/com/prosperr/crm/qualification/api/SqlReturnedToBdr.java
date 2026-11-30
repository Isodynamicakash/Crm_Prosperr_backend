package com.prosperr.crm.qualification.api;

import java.util.UUID;

/** The AE handed an account at L1 or before back to the BDR who sourced it. */
public record SqlReturnedToBdr(UUID submissionId, UUID accountId, UUID bdrId, UUID aeId, String reason) {}