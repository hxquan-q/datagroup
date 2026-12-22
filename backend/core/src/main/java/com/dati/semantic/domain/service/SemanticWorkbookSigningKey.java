package com.dati.semantic.domain.service;

import com.dati.base.EncryptionUtils;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;

/** Provides the purpose-isolated signing key for semantic workbook baselines. */
@Component
public class SemanticWorkbookSigningKey {

    public SecretKey get() {
        return EncryptionUtils.semanticWorkbookSigningKey();
    }
}
