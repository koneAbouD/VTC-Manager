-- Ce que chaque chauffeur devait d'une dette collective dans un arrêté, et ce
-- qu'il en a réglé.
--
-- Chacun paie sa part et rien de plus : une contravention peut donc rester
-- ouverte alors que l'un a soldé sa moitié. Sans cette trace, l'arrêté suivant
-- rediviserait le reste entre tous et ferait payer deux fois celui qui est à jour.
CREATE TABLE IF NOT EXISTS parts_collectives_arrete (
    id             BIGSERIAL      PRIMARY KEY,
    arrete_id      BIGINT         NOT NULL,
    document_type  VARCHAR(20)    NOT NULL,
    document_id    BIGINT         NOT NULL,
    chauffeur_id   BIGINT         NOT NULL,
    du             NUMERIC(19, 2) NOT NULL,            -- sa part, en entrant dans l'arrêté
    regle          NUMERIC(19, 2) NOT NULL,            -- ce que ses cotisations en ont payé
    created_at     TIMESTAMP,
    CONSTRAINT fk_parts_collectives_arrete_arrete FOREIGN KEY (arrete_id) REFERENCES arretes_compte(id)
);

CREATE INDEX IF NOT EXISTS idx_parts_collectives_arrete_arrete ON parts_collectives_arrete(arrete_id);
CREATE INDEX IF NOT EXISTS idx_parts_collectives_arrete_document
    ON parts_collectives_arrete(document_type, document_id);
