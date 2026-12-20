package com.tmk.vtcmanager.interfaces.rest.arrete.dto.response;

import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** Arrêté de compte : en-tête + lignes snapshot + règlements. Sert aussi à l'aperçu. */
public record ArreteResponse(
        Long id,
        PerimetreArrete perimetre,
        Long perimetreId,
        String perimetreLibelle,
        LocalDate periodeDebut,
        LocalDate periodeFin,
        LocalDate dateArrete,
        String reference,
        String statut,
        String motifAnnulation,
        BigDecimal totalRestitue,
        BigDecimal resteNet,
        List<LigneArreteResponse> lignes,
        List<ReglementArreteResponse> reglements,
        /** Créances laissées ouvertes, datées jusqu'à la fin de période. */
        List<DetteRestanteArreteResponse> dettesRestantes,
        /** Ce que chaque chauffeur doit des dettes collectives. Vide sur un arrêté ancien. */
        List<PartCollectiveResponse> partsCollectives,
        /** Mois de l'arrêté précédent, d'où viennent les dettes antérieures. Null hors décompte ou sans précédent. */
        LocalDate precedentDebut,
        LocalDate precedentFin,
        /** Contraventions individuelles sans conducteur connu : dues, mais pas par l'équipe. Vide hors décompte. */
        Set<Long> contraventionsSansChauffeur,
        /** Recettes annulées de la période, hors calcul. Vide hors décompte. */
        List<RecetteAnnuleeResponse> recettesAnnulees
) {}
