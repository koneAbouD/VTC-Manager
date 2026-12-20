package com.tmk.vtcmanager.application.ports.persistence;

import com.tmk.vtcmanager.application.domain.arrete.ArreteCompte;
import com.tmk.vtcmanager.application.domain.arrete.ChauffeurArrete;
import com.tmk.vtcmanager.application.domain.arrete.DetteRestanteArrete;
import com.tmk.vtcmanager.application.domain.arrete.LigneArrete;
import com.tmk.vtcmanager.application.domain.arrete.PartCollective;
import com.tmk.vtcmanager.application.domain.arrete.PerimetreArrete;
import com.tmk.vtcmanager.application.domain.arrete.ReglementArrete;
import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Persistance des arrêtés de compte (en-tête + lignes snapshot + règlements). */
public interface ArreteCompteRepository {

    /**
     * Prend le verrou qui sérialise l'exécution et l'annulation des arrêtés,
     * jusqu'à la fin de la transaction courante.
     *
     * <p>Une créance ouverte n'est marquée nulle part comme « en cours
     * d'arrêté » : deux arrêtés simultanés — l'un par chauffeur, l'autre par le
     * véhicule qu'il conduit — la voient tous les deux et l'éteignent deux fois.
     * Aucune contrainte de base ne peut le rattraper, le montant encaissé étant
     * recalculé par somme. Les arrêtés se comptent en unités par jour : les
     * sérialiser ne coûte rien et ferme le trou entièrement.
     */
    void verrouillerExecution();

    /** Insère l'en-tête et renvoie l'arrêté avec son id (nécessaire aux FK). */
    ArreteCompte enregistrerEntete(ArreteCompte arrete);

    /** Insère les lignes snapshot (chacune porte son arrete_id). */
    void enregistrerLignes(List<LigneArrete> lignes);

    /** Insère les règlements par bénéficiaire (chacun porte son arrete_id). */
    void enregistrerReglements(List<ReglementArrete> reglements);

    /** Insère le détail des dettes laissées ouvertes (chacune porte son arrete_id). */
    void enregistrerDettesRestantes(List<DetteRestanteArrete> dettes);

    /** Insère la part de chacun dans les dettes collectives (chacune porte son arrete_id). */
    void enregistrerPartsCollectives(List<PartCollective> parts);

    /**
     * Ce que les chauffeurs d'un véhicule doivent encore de leur part des dettes
     * collectives, lu pour chaque dette sur son dernier arrêté <b>valide</b>.
     */
    List<PartCollective> findPartsCollectivesOuvertes(Long vehiculeId);

    /** Charge l'arrêté complet (en-tête + lignes + règlements + dettes restantes + parts collectives). */
    Optional<ArreteCompte> findById(Long id);

    /**
     * En-tête du dernier arrêté <b>valide</b> du périmètre dont la période
     * s'achève avant {@code avant}. {@code arreteId} est l'arrêté que l'on
     * édite : ceux enregistrés après lui ne le précèdent pas, même sur un mois
     * plus ancien ; null pour un aperçu, que tous précèdent.
     */
    Optional<ArreteCompte> findPrecedent(PerimetreArrete perimetre, Long perimetreId,
                                         LocalDate avant, Long arreteId);

    /**
     * Historique, du plus récent au plus ancien, éventuellement restreint aux
     * arrêtés dont la date d'arrêté tombe entre {@code debut} et {@code fin}
     * (bornes incluses ; null = pas de borne).
     */
    List<ArreteCompte> findAll(LocalDate debut, LocalDate fin);

    /** Arrêtés dont un règlement concerne ce chauffeur (relevé de compte). */
    List<ArreteCompte> findByBeneficiaire(Long chauffeurId);

    /**
     * Chauffeurs que l'arrêté concerne — bénéficiaires d'un règlement et
     * débiteurs d'une ligne — avec leur téléphone. Vide si l'arrêté n'existe pas.
     */
    List<ChauffeurArrete> findChauffeursConcernes(Long arreteId);

    /** Passe l'arrêté en ANNULE avec son motif. */
    void annuler(Long id, String motif);

    /**
     * Vrai si un arrêté <b>valide</b> a déjà pris ce document dans son
     * décompte. Le snapshot nomme un chauffeur et le décompte est parti : la
     * créance ne peut plus changer de débiteur tant que l'arrêté tient.
     */
    boolean existeLigneValidePourDocument(TypeDocumentCreance document, Long documentId);

    /**
     * Référence de l'arrêté (valide) dont chaque écriture est la compensation,
     * indexée par id d'opération. Les opérations qui ne compensent rien sont
     * absentes de la map.
     */
    Map<Long, String> referencesArreteParOperationCompensation(Collection<Long> operationIds);

    boolean existsByReference(String reference);
}
