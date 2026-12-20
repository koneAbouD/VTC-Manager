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

/// Ce que deviennent les cotisations d'un chauffeur.
class PartChauffeur {
  final String nom;
  final double cotisations;
  final double anterieures;
  final double collectives;
  final double individuelles;

  /// Réglé pour un collègue ou le véhicule ; négatif, l'aide reçue.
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

  /// Reste dû que personne ne porte, par libellé : sans lui, le total ne
  /// retomberait pas sur celui des dettes.
  final Map<String, double> sansPorteur;

  const DecompteArrete._(this.arrete, this.anterieures, this.collectives,
      this.individuelles, this.parts, this.sansPorteur);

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
    final sansPorteur = <String, double>{};
    if (parVehicule) {
      for (final d in dettes) {
        if (d.reste <= 0) continue;
        if (!d.sansChauffeur && !(d.collective && equipe.length < 2)) continue;
        sansPorteur.update(
            d.sansChauffeur
                ? 'Sans chauffeur (contraventions)'
                : 'Équipe (dettes collectives)',
            (v) => v + d.reste,
            ifAbsent: () => d.reste);
      }
    }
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
        _parts(arrete, dettes, equipe, avant, parVehicule), sansPorteur);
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

  /// Les bénéficiaires, puis les débiteurs sans cotisation. La part collective
  /// est la même pour tous ceux qui ont cotisé ; ce qu'un collègue a complété se
  /// lit dans « Autres », en plus chez l'un et en moins chez l'autre.
  static List<PartChauffeur> _parts(
      ArreteCompte arrete,
      List<DetteDecompte> dettes,
      List<ReglementArrete> equipe,
      bool Function(DetteDecompte) avant,
      bool parVehicule) {
    final regle = <int, double>{};
    final regleAnterieur = <int, double>{};
    final reste = <int, double>{};
    final noms = <int, String?>{};
    var collectivesAnterieures = 0.0;
    var collectivesPeriode = 0.0;
    var resteCollectif = 0.0;
    var nbCollectives = 0;
    void ajouter(Map<int, double> m, int id, double v) =>
        m.update(id, (x) => x + v, ifAbsent: () => v);
    for (final d in dettes) {
      if (d.collective) {
        if (avant(d)) {
          collectivesAnterieures += d.compense;
        } else {
          collectivesPeriode += d.compense;
        }
        nbCollectives++;
        resteCollectif += d.reste;
      }
      final id = d.chauffeurId;
      if (id == null) continue;
      noms[id] ??= d.chauffeurNom;
      ajouter(regle, id, d.compense);
      if (avant(d)) ajouter(regleAnterieur, id, d.compense);
      ajouter(reste, id, d.reste);
    }

    String nommer(int id, String? nom) => nom ?? 'Chauffeur #$id';
    final parts = <PartChauffeur>[];
    for (final r in arrete.reglements) {
      final id = r.chauffeurId;
      final total = r.totalCreancesCompensees;
      final sesDettes =
          math.min(total - (r.partDettesCollectives ?? 0), regle[id] ?? 0.0);
      final sesAnterieures = math.min(sesDettes, regleAnterieur[id] ?? 0.0);
      final rang = parVehicule ? equipe.indexOf(r) : -1;
      final n = equipe.length;
      var partAnterieure =
          rang < 0 ? 0.0 : partEgale(collectivesAnterieures, rang, n);
      var partPeriode = rang < 0 ? 0.0 : partEgale(collectivesPeriode, rang, n);
      var autres = total - sesDettes - partAnterieure - partPeriode;
      // Le calcul arrondit dette par dette : quelques francs d'écart ne sont
      // pas une aide, ils restent dans la part.
      if (rang >= 0 && autres.abs() < nbCollectives * n) {
        if (collectivesPeriode > 0) {
          partPeriode += autres;
        } else {
          partAnterieure += autres;
        }
        autres = 0;
      }
      // Un arrêté ancien n'a pas le détail de ses dettes : son report fait foi.
      var du = math.max(reste[id] ?? 0.0, r.reliquatReporte);
      if (n > 1 && rang >= 0) du += partEgale(resteCollectif, rang, n);
      parts.add(PartChauffeur(nommer(id, r.chauffeurNom),
          cotisations: r.totalCotisations,
          anterieures: sesAnterieures + partAnterieure,
          collectives: partPeriode,
          individuelles: sesDettes - sesAnterieures,
          autres: autres,
          verse: r.montantNet,
          reste: du));
      noms.remove(id);
    }
    noms.forEach((id, nom) =>
        parts.add(PartChauffeur(nommer(id, nom), reste: reste[id] ?? 0)));
    return parts;
  }
}
