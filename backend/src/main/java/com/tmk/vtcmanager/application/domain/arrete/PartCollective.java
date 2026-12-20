package com.tmk.vtcmanager.application.domain.arrete;

import com.tmk.vtcmanager.application.domain.finance.TypeDocumentCreance;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Ce qu'un chauffeur doit d'une dette collective, et ce que ses cotisations en
 * règlent. Enregistrée avec l'arrêté : le suivant y lit qui doit encore sa part.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PartCollective {

    private Long arreteId;
    private TypeDocumentCreance document;
    private Long documentId;
    private Long chauffeurId;
    /** Nom du chauffeur (résolu à la lecture, ou à l'aperçu). */
    private String chauffeurNom;
    /** Ce qu'on peut lui demander au plus. */
    private BigDecimal du;
    /**
     * Ce qu'il doit quoi qu'il arrive : {@link #du}, sauf quand il est seul à
     * avoir cotisé. Il règle alors ce qu'il peut, mais le reste demeure à
     * l'équipe plutôt qu'à lui seul.
     */
    private BigDecimal duFerme;
    private BigDecimal regle;

    /** Sa part telle qu'elle se lit et s'enregistre. */
    public BigDecimal part() {
        return duFerme == null ? du : duFerme.max(regle);
    }

    public BigDecimal reste() {
        return part().subtract(regle);
    }
}
