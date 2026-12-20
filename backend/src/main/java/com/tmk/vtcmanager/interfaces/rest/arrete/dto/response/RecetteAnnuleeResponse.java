package com.tmk.vtcmanager.interfaces.rest.arrete.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Recette annulée rappelée par le décompte : elle explique un jour non réclamé. */
public record RecetteAnnuleeResponse(
        LocalDate date,
        String chauffeurNom,
        String immatriculation,
        BigDecimal montant,
        String motif
) {}
