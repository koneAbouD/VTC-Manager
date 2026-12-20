package com.tmk.vtcmanager.application.usecases.arrete;

import com.tmk.vtcmanager.application.domain.cotisation.LigneCotisation;
import com.tmk.vtcmanager.application.domain.finance.LigneCreance;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.List;

/**
 * Décompte calculé pour UN bénéficiaire chauffeur : son fonds de cotisation de
 * la période face à ses créances ouvertes, l'allocation de compensation (par
 * antériorité), le net à restituer et le reliquat reporté.
 */
@Getter
public class DecompteBeneficiaire {

    private final Long chauffeurId;
    private final String chauffeurNom;
    /** Lignes de cotisation actives de la période (le fonds), à passer RESTITUEE. */
    private final List<LigneCotisation> cotisations;
    private final BigDecimal fond;
    /**
     * Toutes les créances ouvertes retenues, y compris celles que le fonds ne
     * couvre pas. L'écran doit les montrer : ce qui reste dû après l'arrêté
     * fait partie du décompte, au même titre que ce qui est éteint.
     */
    private final List<LigneCreance> creances;
    /**
     * Toutes ses créances ouvertes, décochées comprises : la matière du
     * détail des dettes restant dues.
     */
    private final List<LigneCreance> creancesOuvertes;
    /** Créance compensée → montant imputé (par antériorité). Sous-ensemble de {@link #creances}. */
    private final List<Allocation> allocations;
    private final BigDecimal totalCompense;
    private final BigDecimal net;
    /**
     * Ce qui reste dû après l'arrêté sur SES créances datées jusqu'à la fin de
     * la période — y compris les décochées et le reliquat antérieur non couvert.
     * Les créances postérieures à la période, même compensables, n'en font pas
     * partie : elles relèvent de l'arrêté suivant.
     */
    private final BigDecimal reliquat;
    /**
     * Ce qu'il devait, avant cet arrêté, sur ses créances datées avant le début
     * de la période : le reliquat des périodes précédentes, repris ici.
     */
    private final BigDecimal reliquatAnterieur;
    /**
     * Ce que cet arrêté éteint sur SES créances, d'où que vienne l'argent.
     *
     * <p>Distinct de {@link #totalCompense}, qui dit ce que SON fonds a éteint —
     * chez lui ou, sur un arrêté par véhicule, chez un autre chauffeur. Un
     * chauffeur sans dépôt dont la dette est soldée par le fonds d'un collègue a
     * ici un montant et zéro partout ailleurs : sans ce chiffre, son décompte
     * passerait pour vide et sa créance disparaîtrait de l'écran au moment même
     * où l'arrêté s'apprête à l'éteindre.</p>
     */
    private final BigDecimal compenseSurSesCreances;

    public DecompteBeneficiaire(Long chauffeurId, String chauffeurNom,
                                List<LigneCotisation> cotisations, BigDecimal fond,
                                List<LigneCreance> creances, List<LigneCreance> creancesOuvertes,
                                List<Allocation> allocations,
                                BigDecimal totalCompense, BigDecimal net, BigDecimal reliquat,
                                BigDecimal reliquatAnterieur, BigDecimal compenseSurSesCreances) {
        this.chauffeurId = chauffeurId;
        this.chauffeurNom = chauffeurNom;
        this.cotisations = cotisations;
        this.fond = fond;
        this.creances = creances;
        this.creancesOuvertes = creancesOuvertes;
        this.allocations = allocations;
        this.totalCompense = totalCompense;
        this.net = net;
        this.reliquat = reliquat;
        this.reliquatAnterieur = reliquatAnterieur;
        this.compenseSurSesCreances = compenseSurSesCreances;
    }

    /** Vrai s'il y a quelque chose à montrer : un fonds, une compensation ou un reste dû. */
    public boolean estNonVide() {
        return fond.signum() > 0 || !allocations.isEmpty() || reliquat.signum() > 0
                || compenseSurSesCreances.signum() > 0;
    }

    /**
     * Vrai si l'arrêté <b>écrirait</b> quelque chose pour ce bénéficiaire.
     *
     * <p>Un reliquat seul ne suffit pas : constater qu'un chauffeur reste
     * débiteur est une information d'écran, pas un fait comptable. L'enregistrer
     * produirait un arrêté sans aucune ligne, avec un règlement à zéro — du
     * bruit dans l'historique et dans le relevé du chauffeur.
     */
    public boolean aMatiereAArreter() {
        return fond.signum() > 0 || !allocations.isEmpty();
    }

    /** Ce que son fonds a mis sur les dettes collectives du véhicule, que personne ne porte seul. */
    public BigDecimal partDettesCollectives() {
        return allocations.stream()
                .filter(a -> a.getCreance().getChauffeurId() == null)
                .map(Allocation::getMontant)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Montant imputé à une créance donnée, zéro si le fonds ne l'a pas atteinte. */
    public BigDecimal montantCompense(LigneCreance creance) {
        return allocations.stream()
                .filter(a -> a.getCreance() == creance)
                .map(Allocation::getMontant)
                .findFirst()
                .orElse(BigDecimal.ZERO);
    }

    /** Créance compensée et montant imputé. */
    @Getter
    public static class Allocation {
        private final LigneCreance creance;
        private final BigDecimal montant;

        public Allocation(LigneCreance creance, BigDecimal montant) {
            this.creance = creance;
            this.montant = montant;
        }
    }
}
