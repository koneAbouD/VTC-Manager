package com.tmk.vtcmanager.application.domain.chauffeur;

import com.tmk.vtcmanager.application.domain.vehicule.Vehicule;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.Period;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Chauffeur {

    private Long id;

    /** Jeton de version, relu de la base (voir l'entité JPA). Renvoyé par
     *  l'application qui modifie la fiche : s'il a changé entre-temps, la
     *  modification est refusée plutôt que d'écraser celle d'un autre. */
    private Long version;
    private String nom;
    private String prenom;
    private Genre genre;
    private TypeChauffeur type;
    private LocalDate dateNaissance;
    private String photoUrl;
    private String photoPresignedUrl;
    private String telephone;
    private String email;
    private String adresse;
    private ChauffeurStatus statut;
    /** Statut manuel verrouillant (INACTIF, SUSPENDU). Prioritaire sur le calcul (EN_CONGE/ACTIF). */
    private ChauffeurStatus statutManuel;
    /** Identifiant de l'utilisateur Keycloak associé (app chauffeur). Null si aucun compte. */
    private String keycloakUserId;
    /** Date de prise d'effet de la suspension (renseignée quand le statut passe à SUSPENDU). */
    private LocalDate dateSuspension;
    private LocalDate dateEmbauche;
    private Geolocalisation geolocalisation;
    private Vehicule vehicule;

    /**
     * Renseigné à la lecture seulement : le chauffeur est-il attendu au volant
     * aujourd'hui ? Le statut dit qu'il est en poste, ceci dit si c'est son
     * tour — un binôme en alternance a deux chauffeurs en service dont un seul
     * roule. Calculé par {@code ChauffeursAuProgrammeService}, nul quand la
     * lecture ne s'en soucie pas.
     */
    private Boolean auProgrammeAujourdhui;

    public Integer getAge() {
        if (dateNaissance == null) return null;
        return Period.between(dateNaissance, LocalDate.now()).getYears();
    }

    public String getFullName() {
        return (prenom == null ? "" : prenom) + " " + (nom == null ? "" : nom);
    }

    /**
     * Nom puis premier prénom, pour les colonnes étroites : « Kouassi Jean ».
     * Un prénom composé (« Jean-Baptiste ») compte pour un seul.
     */
    public String nomEtPremierPrenom() {
        String premier = prenom == null ? "" : prenom.trim().split("\\s+")[0];
        return ((nom == null ? "" : nom.trim()) + " " + premier).trim();
    }

    public void assignVehicule(Vehicule vehicule) {
        this.vehicule = vehicule;
    }

    public void unassignVehicule() {
        this.vehicule = null;
    }

    /**
     * Indique si le chauffeur porte un statut manuel verrouillant
     * (INACTIF/SUSPENDU) qui doit primer sur le statut calculé.
     */
    public boolean estVerrouille() {
        return statutManuel != null;
    }

    /**
     * Applique le statut résultant des signaux métier, en respectant un
     * éventuel statut manuel verrouillant.
     *
     * @param enConge une indisponibilité couvre la date du jour
     * @param affecte le chauffeur est affecté à un véhicule
     */
    public void appliquerStatutCalcule(boolean enConge, boolean affecte) {
        this.statut = estVerrouille()
                ? statutManuel
                : ChauffeurStatusPolicy.compute(enConge, affecte);
    }

    /**
     * Applique un statut demandé manuellement (saisie). Les statuts décidés par
     * un humain (INACTIF/SUSPENDU) posent un verrou ; les statuts calculables
     * (ACTIF/EN_CONGE) lèvent le verrou et laissent le recalcul reprendre la main.
     */
    public void appliquerStatutManuel(ChauffeurStatus demande) {
        if (demande == ChauffeurStatus.SUSPENDU) {
            this.statutManuel = ChauffeurStatus.SUSPENDU;
            // Mémorise la date de suspension à la première mise en SUSPENDU
            // (préservée tant que le chauffeur reste suspendu).
            if (this.dateSuspension == null) {
                this.dateSuspension = LocalDate.now();
            }
        } else if (demande == ChauffeurStatus.INACTIF) {
            this.statutManuel = ChauffeurStatus.INACTIF;
            this.dateSuspension = null;
        } else {
            // ACTIF / EN_CONGE : pas de verrou, le statut sera (re)calculé.
            this.statutManuel = null;
            this.dateSuspension = null;
        }
        this.statut = demande;
    }
}
