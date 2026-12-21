package com.tmk.vtcmanager.interfaces.rest.recu.dto;

import com.tmk.vtcmanager.application.domain.finance.LigneCreance;
import com.tmk.vtcmanager.application.domain.operation.ModePaiement;
import com.tmk.vtcmanager.application.domain.recu.LigneRecuPaiement;
import com.tmk.vtcmanager.application.domain.recu.RecuPaiement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Le reçu d'écritures d'un même chauffeur, tel que le PDF le rend : de quoi le
 * proposer à l'envoi et en rédiger le message WhatsApp.
 */
public record RecuResponse(
        String chauffeurNom,
        String chauffeurTelephone,
        List<String> vehicules,
        List<ModePaiement> modesPaiement,
        List<Ligne> lignes,
        BigDecimal total,
        BigDecimal resteDu,
        BigDecimal detteChauffeur,
        List<Creance> creances,
        Boolean chauffeurAuVolant
) {

    public record Ligne(
            String libelle,
            String nature,
            LocalDate journee,
            LocalDate payeLe,
            BigDecimal montant,
            String referenceEcriture,
            String referencePaiement
    ) {}

    /** Une dette du chauffeur : sa nature, sa journée et ce qui en reste à payer. */
    public record Creance(
            String document,
            LocalDate journee,
            BigDecimal restant
    ) {}

    public static RecuResponse depuis(RecuPaiement recu) {
        return new RecuResponse(
                recu.chauffeurNom(),
                recu.chauffeurTelephone(),
                recu.vehicules(),
                recu.modesPaiement(),
                recu.lignes().stream().map(RecuResponse::ligne).toList(),
                recu.total(),
                recu.resteDu(),
                recu.detteChauffeur(),
                recu.creances() == null ? null
                        : recu.creances().stream().map(RecuResponse::creance).toList(),
                recu.chauffeurAuVolant());
    }

    private static Creance creance(LigneCreance c) {
        return new Creance(c.getDocument().name(), c.getDateReference(), c.getRestant());
    }

    private static Ligne ligne(LigneRecuPaiement l) {
        return new Ligne(l.libelle(), l.nature() == null ? null : l.nature().name(),
                l.journee(), l.payeLe(), l.montant(), l.referenceEcriture(), l.referencePaiement());
    }
}
