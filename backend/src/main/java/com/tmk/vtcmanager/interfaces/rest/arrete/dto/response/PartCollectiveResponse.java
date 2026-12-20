package com.tmk.vtcmanager.interfaces.rest.arrete.dto.response;

import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;

import java.math.BigDecimal;

/** Part d'un chauffeur dans une dette collective du véhicule. */
public record PartCollectiveResponse(
        TypeDocumentCreance document,
        Long documentId,
        Long chauffeurId,
        String chauffeurNom,
        /** Ce qu'on peut lui demander au plus. */
        BigDecimal du,
        /** Ce qu'il doit même s'il ne règle rien : moins que {@code du} quand il est seul à avoir cotisé. */
        BigDecimal duFerme,
        BigDecimal regle
) {}
