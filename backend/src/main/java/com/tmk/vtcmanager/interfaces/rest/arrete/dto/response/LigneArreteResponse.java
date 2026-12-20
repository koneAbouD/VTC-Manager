package com.tmk.vtcmanager.interfaces.rest.arrete.dto.response;

import com.tmk.vtcmanager.application.domain.arrete.SensArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Ligne snapshot d'un arrêté : cotisation (CREDIT) ou créance compensée (DEBIT). */
public record LigneArreteResponse(
        TypeDocumentCreance document,
        Long documentId,
        Long chauffeurId,
        String chauffeurNom,
        Long vehiculeId,
        String immatriculation,
        /** Jour couvert par le document (recette, cotisation, faute, infraction). */
        LocalDate dateDocument,
        BigDecimal montant,
        /** Restant dû du document, hors part compensée ici. Null sur un arrêté enregistré. */
        BigDecimal restant,
        /** Montant d'origine du document (recette attendue, amende). Null pour une cotisation enregistrée. */
        BigDecimal montantDu,
        /** Reste dû sur la créance après cet arrêté. Null pour une cotisation ou un arrêté ancien. */
        BigDecimal resteApres,
        SensArrete sens
) {}
