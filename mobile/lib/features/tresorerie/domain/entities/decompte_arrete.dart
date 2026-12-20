import 'dart:math' as math;

import 'compte_courant.dart';

/// Une dette du décompte : ce que l'arrêté en a réglé et ce qu'il en reste.
class DetteDecompte {
  final String document;
  final int documentId;
  final int? chauffeurId;
  DateTime? date;
  String? chauffeurNom;
  String? immatriculation;

  /// Due par l'équipe du véhicule : aucun chauffeur ne la porte seul.
  bool collective;

  /// Contravention individuelle dont on ne connaît pas le conducteur.
  bool sansChauffeur = false;
  double compense = 0;
  double reste = 0;

  DetteDecompte._(this.document, this.documentId, this.chauffeurId)
      : collective = chauffeurId == null;

  /// Ce qu'il restait à payer en entrant dans l'arrêté.
  double get montant => compense + reste;
}

/// Ce qu'un chauffeur a cotisé face à tout ce qu'il doit : ce qui reste lui est
/// versé, ce qui manque est son reste dû.
class PartChauffeur {
  final String nom;
  final double cotisations;
  final double anterieures;
  final double collectives;
  final double individuelles;

  /// Réglé pour un collègue ou le véhicule ; négatif, l'aide reçue. Arrêtés
  /// anciens seulement : chacun ne paie plus que ses dettes.
  final double autres;
  final double verse;
  final double reste;

  const PartChauffeur(this.nom,
      {this.cotisations = 0,
      this.anterieures = 0,
      this.collectives = 0,
      this.individuelles = 0,
      this.autres = 0,
      this.verse = 0,
      this.reste = 0});
}

/// Le contenu du décompte, tel que le PDF le présente.
///
/// Transcrit `ArreteDecomptePdfRenderer` (backend) : mêmes groupes de dettes,
/// mêmes parts. Une règle changée là-bas se reporte ici.
class DecompteArrete {
  final ArreteCompte arrete;
  final List<DetteDecompte> anterieures;
  final List<DetteDecompte> collectives;
  final List<DetteDecompte> individuelles;
  final List<PartChauffeur> parts;

  const DecompteArrete._(this.arrete, this.anterieures, this.collectives,
      this.individuelles, this.parts);

  bool get parVehicule => arrete.perimetre == 'VEHICULE';

  /// Sur un arrêté par chauffeur, les collectives sont rappelées, pas réglées.
  List<DetteDecompte> get dettesComptees => [
        ...anterieures,
        if (parVehicule) ...collectives,
        ...individuelles,
      ];

  bool get aDesCollectives =>
      [...anterieures, ...collectives].any((d) => d.collective);

  factory DecompteArrete.de(ArreteCompte arrete) {
    final parVehicule = arrete.perimetre == 'VEHICULE';
    final debut = arrete.debutMois;
    bool avant(DetteDecompte d) => d.date?.isBefore(debut) ?? false;

    final dettes = _rassembler(arrete, parVehicule);
    final equipe = [
      for (final r in arrete.reglements)
        if (r.totalCotisations > 0) r
    ];
    final anterieures = <DetteDecompte>[];
    final collectives = <DetteDecompte>[];
    final individuelles = <DetteDecompte>[];
    for (final d in dettes) {
      final groupe = avant(d) && (parVehicule || !d.collective)
          ? anterieures
          : d.collective
              ? collectives
              : individuelles;
      groupe.add(d);
    }
    return DecompteArrete._(arrete, anterieures, collectives, individuelles,
        _parts(arrete, dettes, equipe, avant, parVehicule));
  }

  /// Les lignes compensées et les dettes restantes se recoupent sur une créance
  /// entamée : on les fusionne par document, la dette restante faisant foi.
  static List<DetteDecompte> _rassembler(ArreteCompte arrete, bool parVehicule) {
    final dettes = <String, DetteDecompte>{};
    for (final l in arrete.lignes) {
      if (l.estCredit) continue;
      final d = dettes.putIfAbsent('${l.document}:${l.documentId}',
          () => DetteDecompte._(l.document, l.documentId, l.chauffeurId));
      d.date ??= l.dateDocument;
      d.chauffeurNom ??= l.chauffeurNom;
      d.immatriculation ??= l.immatriculation;
      d.compense += l.montant;
      d.reste = math.max(d.reste, l.resteApres ?? 0);
    }
    for (final r in arrete.dettesRestantes) {
      final d = dettes.putIfAbsent('${r.document}:${r.documentId}',
          () => DetteDecompte._(r.document, r.documentId, r.chauffeurId));
      d.date ??= r.dateDocument;
      d.chauffeurNom ??= r.chauffeurNom;
      d.immatriculation ??= r.immatriculation;
      d.reste = r.reste;
    }
    final resultat = <DetteDecompte>[];
    for (final d in dettes.values) {
      if (arrete.estSansChauffeur(d.document, d.documentId, d.chauffeurId)) {
        // Sur un arrêté par chauffeur, ce n'est pas la sienne.
        if (!parVehicule) continue;
        d.collective = false;
        d.sansChauffeur = true;
      }
      resultat.add(d);
    }
    const ordre = ['RECETTE', 'PENALITE', 'CONTRAVENTION'];
    final loin = DateTime(9999);
    return resultat
      ..sort((a, b) {
        final parJour = (a.date ?? loin).compareTo(b.date ?? loin);
        if (parJour != 0) return parJour;
        final parType =
            ordre.indexOf(a.document).compareTo(ordre.indexOf(b.document));
        return parType != 0 ? parType : a.documentId.compareTo(b.documentId);
      });
  }

  /// Les bénéficiaires, puis ceux qui doivent sans avoir cotisé. Chaque dette se
  /// lit chez son débiteur, et chacun porte sa part des dettes collectives.
  ///
  /// Les arrêtés antérieurs au détail des parts les partageaient à égalité entre
  /// ceux qui avaient cotisé, un collègue complétant au besoin : ce qu'il a payé
  /// s'y lit dans « Autres ». Ce que personne ne porte fait une colonne
  /// « Équipe ».
  static List<PartChauffeur> _parts(
      ArreteCompte arrete,
      List<DetteDecompte> dettes,
      List<ReglementArrete> equipe,
      bool Function(DetteDecompte) avant,
      bool parVehicule) {
    final comptes = <int, _Compte>{
      for (final r in arrete.reglements)
        r.chauffeurId: _Compte()..nom = r.chauffeurNom
    };
    final orphelin = _Compte();
    final commun = _Compte();
    // Dettes collectives d'un arrêté sans le détail des parts.
    var ancienAvant = 0.0;
    var ancienPeriode = 0.0;
    var ancienAvantRegle = 0.0;
    var ancienPeriodeRegle = 0.0;
    var nbAnciennes = 0;
    for (final d in dettes) {
      if (!d.collective) {
        final compte = d.sansChauffeur
            ? orphelin
            : comptes.putIfAbsent(d.chauffeurId!, _Compte.new);
        compte.nom ??= d.chauffeurNom;
        if (avant(d)) {
          compte.anterieures += d.montant;
        } else {
          compte.individuelles += d.montant;
        }
        compte.regle += d.compense;
        continue;
      }
      if (!parVehicule) continue;
      if (arrete.partsCollectives.isEmpty) {
        nbAnciennes++;
        if (avant(d)) {
          ancienAvant += d.montant;
          ancienAvantRegle += d.compense;
        } else {
          ancienPeriode += d.montant;
          ancienPeriodeRegle += d.compense;
        }
        continue;
      }
      var nonPartage = d.montant;
      for (final p in arrete.partsCollectives) {
        if (p.document != d.document || p.documentId != d.documentId) continue;
        final compte = comptes.putIfAbsent(p.chauffeurId, _Compte.new);
        compte.nom ??= p.chauffeurNom;
        if (avant(d)) {
          compte.anterieures += p.part;
        } else {
          compte.collectives += p.part;
        }
        compte.regle += p.regle;
        nonPartage -= p.part;
      }
      if (avant(d)) {
        commun.anterieures += nonPartage;
      } else {
        commun.collectives += nonPartage;
      }
    }

    // Seul à avoir cotisé, il ne doit que ce qu'il a réglé : le reste demeure à
    // l'équipe, pour ne pas charger l'un de tout.
    final n = equipe.length;
    final partageAvant = n > 1 ? ancienAvant : (n == 1 ? ancienAvantRegle : 0.0);
    final partagePeriode =
        n > 1 ? ancienPeriode : (n == 1 ? ancienPeriodeRegle : 0.0);
    commun.anterieures += ancienAvant - partageAvant;
    commun.collectives += ancienPeriode - partagePeriode;

    PartChauffeur part(String nom, double cotisations, _Compte c, double autres,
            double verse) =>
        PartChauffeur(nom,
            cotisations: cotisations,
            anterieures: c.anterieures,
            collectives: c.collectives,
            individuelles: c.individuelles,
            autres: autres,
            verse: verse,
            reste: c.reste);
    String nommer(int id, String? nom) => nom ?? 'Chauffeur #$id';

    final parts = <PartChauffeur>[];
    for (final r in arrete.reglements) {
      final compte = comptes.remove(r.chauffeurId);
      if (compte == null) continue;
      // Un arrêté ancien n'a pas le détail de ses dettes : son report fait foi.
      final propres = dettes
          .where((d) => !d.collective && d.chauffeurId == r.chauffeurId)
          .fold(0.0, (s, d) => s + d.reste);
      compte.individuelles += math.max(0.0, r.reliquatReporte - propres);
      final rang = nbAnciennes > 0 ? equipe.indexOf(r) : -1;
      if (rang >= 0) {
        compte.anterieures += partEgale(partageAvant, rang, n);
        compte.collectives += partEgale(partagePeriode, rang, n);
        compte.regle += partEgale(ancienAvantRegle, rang, n) +
            partEgale(ancienPeriodeRegle, rang, n);
      }
      var autres = r.totalCreancesCompensees - compte.regle;
      // Les arrondis, dette par dette, ne sont pas une aide : ils restent dans
      // la part.
      if (rang >= 0 && autres.abs() < nbAnciennes * n) {
        if (ancienPeriode > 0) {
          compte.collectives += autres;
        } else {
          compte.anterieures += autres;
        }
        compte.regle += autres;
        autres = 0;
      }
      parts.add(part(nommer(r.chauffeurId, compte.nom), r.totalCotisations,
          compte, autres, r.montantNet));
    }
    // Sans cotisation, ce qui a été réglé de ses dettes l'a été par un collègue.
    comptes.forEach((id, c) =>
        parts.add(part(nommer(id, c.nom), 0, c, 0 - c.regle, 0)));
    // De même pour les contraventions dont on ne connaît pas le conducteur.
    if (orphelin.anterieures + orphelin.individuelles > 0) {
      parts.add(part('Sans chauffeur', 0, orphelin, 0 - orphelin.regle, 0));
    }
    if (commun.reste > 0) parts.add(part('Équipe', 0, commun, 0, 0));
    return parts;
  }
}

/// Ce qu'un chauffeur doit en entrant dans l'arrêté, et ce qui en a été réglé.
class _Compte {
  String? nom;
  double anterieures = 0;
  double collectives = 0;
  double individuelles = 0;
  double regle = 0;

  double get reste => anterieures + collectives + individuelles - regle;
}
