package com.tmk.vtcmanager.application.ports.persistence;

import com.tmk.vtcmanager.application.domain.finance.CreanceChauffeur;
import com.tmk.vtcmanager.application.domain.finance.CreanceVehicule;
import com.tmk.vtcmanager.application.domain.finance.FiltreCreances;
import com.tmk.vtcmanager.application.domain.finance.LigneCreance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Projections sur la vue v_creances_chauffeurs (balance des tiers). */
public interface CreanceRepository {

    /**
     * Balance âgée de l'actif : chaque créance est comptée au chauffeur de son
     * document, dettes collectives comprises. Le mode de partage dit qui paie,
     * pas si la somme est due — le bilan et la provision ne doivent pas en
     * dépendre. Même périmètre que {@link #getBalanceAgeeALaDate}.
     */
    List<CreanceChauffeur> getBalanceAgee();

    /**
     * Balance âgée par débiteur, triée par total décroissant : ce que chaque
     * chauffeur doit en propre, restreint au mois et au mot-clé de
     * {@code filtre}. Les dettes collectives se lisent par véhicule.
     */
    List<CreanceChauffeur> getBalanceAgee(FiltreCreances filtre);

    /**
     * Même balance, mais reconstituée telle qu'elle se présentait au soir de
     * {@code date} : documents nés à cette date au plus tard, diminués des seuls
     * règlements intervenus jusque-là, et tranches d'ancienneté comptées depuis
     * ce jour. C'est cette lecture — et non le stock courant — qui doit entrer
     * dans les états d'une période clôturée.
     */
    List<CreanceChauffeur> getBalanceAgeeALaDate(LocalDate date);

    /** Documents ouverts d'un chauffeur, du plus ancien au plus récent. */
    default List<LigneCreance> getLignesCreance(Long chauffeurId) {
        return getLignesCreance(chauffeurId, FiltreCreances.AUCUN);
    }

    List<LigneCreance> getLignesCreance(Long chauffeurId, FiltreCreances filtre);

    /**
     * Cotisations échues d'un chauffeur qui ne sont pas entièrement versées, de
     * la plus ancienne à la plus récente : dû moins encaissements non annulés,
     * cotisations annulées ou restituées exclues. Absentes de la vue des
     * créances (c'est une épargne, pas une dette), elles se lisent à part pour
     * qui veut dire au chauffeur tout ce qu'il lui reste à verser.
     */
    List<LigneCreance> getCotisationsOuvertes(Long chauffeurId);

    /** Balance âgée agrégée par véhicule, triée par total décroissant. */
    default List<CreanceVehicule> getBalanceAgeeParVehicule() {
        return getBalanceAgeeParVehicule(FiltreCreances.AUCUN);
    }

    List<CreanceVehicule> getBalanceAgeeParVehicule(FiltreCreances filtre);

    /** Documents ouverts rattachés à un véhicule, du plus ancien au plus récent. */
    default List<LigneCreance> getLignesCreanceParVehicule(Long vehiculeId) {
        return getLignesCreanceParVehicule(vehiculeId, FiltreCreances.AUCUN);
    }

    List<LigneCreance> getLignesCreanceParVehicule(Long vehiculeId, FiltreCreances filtre);

    /**
     * Montant encaissé auprès des chauffeurs pour des contraventions non
     * encore reversées à l'État (dette envers l'État).
     */
    BigDecimal getMontantAReverserEtat();

    /**
     * Même dette, arrêtée au soir de {@code date} : sommes déjà encaissées à
     * cette date et pas encore reversées ce jour-là.
     */
    BigDecimal getMontantAReverserEtatALaDate(LocalDate date);

    /**
     * Reste à encaisser, à l'instant, sur les recettes, les cotisations et les
     * amendes nées entre {@code debut} et {@code fin} (incluses), tous
     * chauffeurs confondus : le « manquant » du tableau de bord.
     *
     * <p>La cotisation y entre alors qu'elle n'est pas une créance (épargne du
     * chauffeur, absente de la vue et de la balance âgée) : non versée, elle
     * manque pourtant à l'encaissement du jour. Les contraventions de l'État
     * n'y entrent pas : ce n'est pas l'entreprise qu'on paie.
     */
    BigDecimal getResteAEncaisser(LocalDate debut, LocalDate fin);
}
