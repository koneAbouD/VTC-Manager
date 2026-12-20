-- Contraventions en dette collective ou individuelle, au choix de la condition
-- de travail du véhicule (collective par défaut).
--
-- Collective : la contravention est due par l'équipe du véhicule, quel que soit
-- le chauffeur qui conduisait. Elle prend dans la vue la forme qu'avait déjà la
-- contravention sans chauffeur : tiers_type 'VEHICULE', que l'arrêté par
-- véhicule fait payer au fonds commun. Le rattachement au chauffeur reste dans
-- la table contraventions : c'est la dette qui change de porteur, pas les faits.
--
-- Individuelle : le chauffeur rattaché la doit seul, comme jusqu'ici.
--
-- Sans équipe — un seul chauffeur, ou pas de condition de travail — il n'y a
-- pas de collectif : la contravention reste au chauffeur rattaché.
ALTER TABLE condition_travail
    ADD COLUMN IF NOT EXISTS contraventions_collectives BOOLEAN NOT NULL DEFAULT TRUE;

-- Part des dettes collectives dans ce que le fonds du chauffeur a réglé. NULL
-- sur les arrêtés antérieurs : la répartition n'y était pas consignée.
ALTER TABLE reglements_arrete
    ADD COLUMN IF NOT EXISTS part_dettes_collectives NUMERIC(19, 2);

-- chauffeur_rattache_id : le chauffeur du document, même quand la dette est
-- collective. Les totaux du bilan s'y réfèrent, pour qu'un changement de mode
-- ne fasse pas sortir la créance de l'actif.
DROP VIEW IF EXISTS v_creances_chauffeurs;

CREATE VIEW v_creances_chauffeurs AS
SELECT *
FROM (
    SELECT 'CHAUFFEUR'            AS tiers_type,
           lr.chauffeur_id        AS tiers_id,
           'ILS_ME_DOIVENT'       AS sens,
           'RECETTE'              AS document,
           lr.id                  AS document_id,
           lr.vehicule_id         AS vehicule_id,
           lr.date_recette        AS date_reference,
           lr.montant_attendu     AS montant_du,
           enc.regle              AS montant_regle,
           lr.montant_attendu - enc.regle AS restant,
           lr.chauffeur_id        AS chauffeur_rattache_id
    FROM lignes_recette lr
    CROSS JOIN LATERAL (
        SELECT COALESCE(SUM(e.montant), 0) AS regle
        FROM encaissements e
        WHERE e.ligne_recette_id = lr.id
          AND e.annule_le IS NULL
    ) enc
    WHERE lr.statut <> 'ANNULEE'
      AND lr.annule_le IS NULL
      AND lr.chauffeur_id IS NOT NULL
      AND lr.montant_attendu IS NOT NULL
      AND lr.date_recette <= CURRENT_DATE

    UNION ALL

    SELECT 'CHAUFFEUR', lp.chauffeur_id, 'ILS_ME_DOIVENT',
           'PENALITE', lp.id, lp.vehicule_id,
           COALESCE(lp.date_faute, lp.date_generation),
           lp.montant, enc.regle,
           lp.montant - enc.regle,
           lp.chauffeur_id
    FROM lignes_penalite lp
    CROSS JOIN LATERAL (
        SELECT COALESCE(SUM(e.montant), 0) AS regle
        FROM encaissements_penalite e
        WHERE e.ligne_penalite_id = lp.id
          AND e.annule_le IS NULL
    ) enc
    WHERE lp.type_sanction = 'AMENDE'
      AND lp.statut NOT IN ('ANNULEE', 'LEVEE')
      AND lp.annule_le IS NULL
      AND lp.chauffeur_id IS NOT NULL
      AND lp.montant IS NOT NULL
      AND COALESCE(lp.date_faute, lp.date_generation) <= CURRENT_DATE

    UNION ALL

    -- La contravention n'a pas de table d'encaissements : son montant_paye est
    -- la seule trace du règlement. Une contravention s'annule par annule_le, pas
    -- (seulement) par son statut : les deux sont testés.
    SELECT CASE WHEN porteur.vehicule THEN 'VEHICULE' ELSE 'CHAUFFEUR' END,
           CASE WHEN porteur.vehicule THEN ct.vehicule_id ELSE ct.chauffeur_id END, 'ILS_ME_DOIVENT',
           'CONTRAVENTION', ct.id, ct.vehicule_id,
           ct.date_infraction,
           ct.montant, COALESCE(ct.montant_paye, 0),
           ct.montant - COALESCE(ct.montant_paye, 0),
           ct.chauffeur_id
    FROM contraventions ct
    LEFT JOIN vehicules veh ON veh.id = ct.vehicule_id
    LEFT JOIN condition_travail cond ON cond.id = veh.condition_travail_id
    CROSS JOIN LATERAL (
        SELECT ct.chauffeur_id IS NULL
               OR COALESCE(cond.contraventions_collectives AND cond.nb_chauffeurs > 1, FALSE) AS vehicule
    ) porteur
    WHERE COALESCE(ct.statut, 'EN_ATTENTE') <> 'ANNULE'
      AND ct.annule_le IS NULL
      AND (ct.chauffeur_id IS NOT NULL OR ct.vehicule_id IS NOT NULL)
      AND ct.montant IS NOT NULL
      AND ct.date_infraction <= CURRENT_DATE
) creances
WHERE creances.restant > 0;
