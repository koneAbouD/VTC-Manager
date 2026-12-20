/// Solde de compte courant d'un tiers (chauffeur ou véhicule) : le fonds de
/// cotisation restituable face aux créances ouvertes, ventilées par antériorité.
///
/// La compensation se fait toujours **par chauffeur** — le dépôt de l'un ne peut
/// pas éteindre la dette d'un autre. Sur l'axe véhicule, où plusieurs chauffeurs
/// se croisent, les deux faces du solde coexistent donc : [net] est ce qu'un
/// arrêté verserait réellement, [resteDu] ce qui resterait à leur charge. Sur
/// l'axe chauffeur, l'un des deux est toujours nul.
class CompteCourant {
  final int tiersId;
  final String libelle;
  final double fondsCotisation;
  final double du0a7Jours;
  final double du8a30Jours;
  final double duPlus30Jours;
  final double totalCreances;

  /// Montant réellement restituable : Σ max(fonds − créances, 0) par chauffeur.
  final double net;

  /// Ce qui resterait dû après compensation : Σ max(créances − fonds, 0).
  final double resteDu;

  const CompteCourant({
    required this.tiersId,
    required this.libelle,
    required this.fondsCotisation,
    required this.du0a7Jours,
    required this.du8a30Jours,
    required this.duPlus30Jours,
    required this.totalCreances,
    required this.net,
    required this.resteDu,
  });

  bool get estCrediteur => net > 0;

  /// Vrai quand les deux faces coexistent : un véhicule dont un chauffeur est
  /// créditeur et un autre débiteur. Un seul chiffre y serait mensonger.
  bool get aDeuxFaces => net > 0 && resteDu > 0;

  factory CompteCourant.fromJson(Map<String, dynamic> j) => CompteCourant(
        tiersId: (j['tiersId'] as num).toInt(),
        libelle: j['libelle'] ?? '',
        fondsCotisation: (j['fondsCotisation'] as num?)?.toDouble() ?? 0,
        du0a7Jours: (j['du0a7Jours'] as num?)?.toDouble() ?? 0,
        du8a30Jours: (j['du8a30Jours'] as num?)?.toDouble() ?? 0,
        duPlus30Jours: (j['duPlus30Jours'] as num?)?.toDouble() ?? 0,
        totalCreances: (j['totalCreances'] as num?)?.toDouble() ?? 0,
        net: (j['net'] as num?)?.toDouble() ?? 0,
        resteDu: (j['resteDu'] as num?)?.toDouble() ?? 0,
      );
}

/// Ligne snapshot d'un arrêté : cotisation (CREDIT) ou créance compensée (DEBIT).
class LigneArrete {
  final String document; // COTISATION | RECETTE | PENALITE | CONTRAVENTION
  final int documentId;
  final int? chauffeurId;
  final String? chauffeurNom;
  final int? vehiculeId;
  final String? immatriculation;

  /// Jour couvert par le document (recette, cotisation, faute, infraction) :
  /// ce que l'utilisateur reconnaît de la ligne. Null si le serveur n'a pas pu
  /// le résoudre — on retombe alors sur l'identifiant.
  final DateTime? dateDocument;

  /// Part que cet arrêté éteint.
  final double montant;

  /// Ce que le document doit encore, indépendamment de cette part. Servi par
  /// l'aperçu seulement : un arrêté enregistré ne fige que ce qui a été fait.
  final double? restant;

  /// Ce que le document réclamait à l'origine — recette attendue, montant de
  /// l'amende. Servi par l'aperçu seulement, comme [restant] : c'est à lui que
  /// l'utilisateur reconnaît la créance.
  final double? montantDu;

  /// Ce qui reste dû sur la créance une fois la part de cet arrêté imputée.
  /// Figé à l'enregistrement ; null pour une cotisation et pour les arrêtés
  /// antérieurs à cette donnée.
  final double? resteApres;
  final String sens; // CREDIT | DEBIT

  const LigneArrete({
    required this.document,
    required this.documentId,
    this.chauffeurId,
    this.chauffeurNom,
    this.vehiculeId,
    this.immatriculation,
    this.dateDocument,
    required this.montant,
    this.restant,
    this.montantDu,
    this.resteApres,
    required this.sens,
  });

  bool get estCredit => sens == 'CREDIT';

  /// Dette de l'équipe du véhicule : aucun chauffeur ne la porte seul.
  bool get estCollective => !estCredit && chauffeurId == null;

  /// Le dû de la ligne. Hors aperçu le serveur ne l'envoie pas : le montant
  /// figé est alors tout ce qu'on sait du document.
  double get du => restant ?? montant;

  /// Le montant d'origine du document, avec le même repli que [du] : hors
  /// aperçu, la part figée est tout ce dont on dispose.
  double get origine => montantDu ?? du;

  factory LigneArrete.fromJson(Map<String, dynamic> j) => LigneArrete(
        document: j['document'] ?? '',
        documentId: (j['documentId'] as num).toInt(),
        chauffeurId: (j['chauffeurId'] as num?)?.toInt(),
        chauffeurNom: j['chauffeurNom'] as String?,
        vehiculeId: (j['vehiculeId'] as num?)?.toInt(),
        immatriculation: j['immatriculation'] as String?,
        dateDocument: j['dateDocument'] != null
            ? DateTime.parse(j['dateDocument'] as String)
            : null,
        montant: (j['montant'] as num?)?.toDouble() ?? 0,
        restant: (j['restant'] as num?)?.toDouble(),
        montantDu: (j['montantDu'] as num?)?.toDouble(),
        resteApres: (j['resteApres'] as num?)?.toDouble(),
        sens: j['sens'] ?? '',
      );
}

/// Créance que l'arrêté laisse ouverte, datée jusqu'à la fin de sa période : le
/// détail du reste dû reporté sur l'arrêté suivant.
class DetteRestanteArrete {
  final String document; // RECETTE | PENALITE | CONTRAVENTION
  final int documentId;

  /// Null : dette collective, due par l'équipe du véhicule.
  final int? chauffeurId;
  final String? chauffeurNom;
  final int? vehiculeId;
  final String? immatriculation;
  final DateTime? dateDocument;

  /// Ce que le document réclamait à l'origine.
  final double? montantDu;

  /// Ce qu'il doit encore après l'arrêté.
  final double reste;

  const DetteRestanteArrete({
    required this.document,
    required this.documentId,
    this.chauffeurId,
    this.chauffeurNom,
    this.vehiculeId,
    this.immatriculation,
    this.dateDocument,
    this.montantDu,
    required this.reste,
  });

  bool get estCollective => chauffeurId == null;

  /// Vrai si la créance a déjà été entamée : son reste n'est pas son montant.
  bool get entamee => montantDu != null && montantDu! > reste;

  factory DetteRestanteArrete.fromJson(Map<String, dynamic> j) =>
      DetteRestanteArrete(
        document: j['document'] ?? '',
        documentId: (j['documentId'] as num).toInt(),
        chauffeurId: (j['chauffeurId'] as num?)?.toInt(),
        chauffeurNom: j['chauffeurNom'] as String?,
        vehiculeId: (j['vehiculeId'] as num?)?.toInt(),
        immatriculation: j['immatriculation'] as String?,
        dateDocument: j['dateDocument'] != null
            ? DateTime.parse(j['dateDocument'] as String)
            : null,
        montantDu: (j['montantDu'] as num?)?.toDouble(),
        reste: (j['reste'] as num?)?.toDouble() ?? 0,
      );
}

/// Part d'un chauffeur dans une dette collective du véhicule.
class PartCollective {
  final String document;
  final int documentId;
  final int chauffeurId;
  final String? chauffeurNom;

  /// Ce qu'on peut lui demander au plus.
  final double du;

  /// Ce qu'il doit même s'il ne règle rien : moins que [du] quand il est seul à
  /// avoir cotisé, le reste demeurant alors à l'équipe.
  final double duFerme;
  final double regle;

  const PartCollective({
    required this.document,
    required this.documentId,
    required this.chauffeurId,
    this.chauffeurNom,
    required this.du,
    required this.duFerme,
    this.regle = 0,
  });

  /// Sa part telle qu'elle se lit.
  double get part => duFerme > regle ? duFerme : regle;
  double get reste => part - regle;

  PartCollective reglee(double montant) => PartCollective(
      document: document,
      documentId: documentId,
      chauffeurId: chauffeurId,
      chauffeurNom: chauffeurNom,
      du: du,
      duFerme: duFerme,
      regle: montant);

  factory PartCollective.fromJson(Map<String, dynamic> j) {
    final du = (j['du'] as num?)?.toDouble() ?? 0;
    return PartCollective(
      document: j['document'] ?? '',
      documentId: (j['documentId'] as num).toInt(),
      chauffeurId: (j['chauffeurId'] as num).toInt(),
      chauffeurNom: j['chauffeurNom'] as String?,
      du: du,
      duFerme: (j['duFerme'] as num?)?.toDouble() ?? du,
      regle: (j['regle'] as num?)?.toDouble() ?? 0,
    );
  }
}

/// Règlement d'un arrêté pour un bénéficiaire chauffeur.
class ReglementArrete {
  final int chauffeurId;
  final String? chauffeurNom;
  final double totalCotisations;
  final double totalCreancesCompensees;

  /// Part de [totalCreancesCompensees] allée aux dettes collectives du
  /// véhicule. Nulle sur un arrêté antérieur à cette donnée.
  final double? partDettesCollectives;
  final double montantNet;

  /// Reste dû sur les créances datées jusqu'à la fin de période, reporté sur
  /// l'arrêté suivant.
  final double reliquatReporte;

  /// Reste dû des périodes précédentes, repris par cet arrêté.
  final double reliquatAnterieur;
  final String? modePaiement;
  final int? operationDecaissementId;

  const ReglementArrete({
    required this.chauffeurId,
    this.chauffeurNom,
    required this.totalCotisations,
    required this.totalCreancesCompensees,
    this.partDettesCollectives,
    required this.montantNet,
    required this.reliquatReporte,
    this.reliquatAnterieur = 0,
    this.modePaiement,
    this.operationDecaissementId,
  });

  bool get aRestitution => montantNet > 0;

  factory ReglementArrete.fromJson(Map<String, dynamic> j) => ReglementArrete(
        chauffeurId: (j['chauffeurId'] as num).toInt(),
        chauffeurNom: j['chauffeurNom'],
        totalCotisations: (j['totalCotisations'] as num?)?.toDouble() ?? 0,
        totalCreancesCompensees:
            (j['totalCreancesCompensees'] as num?)?.toDouble() ?? 0,
        partDettesCollectives:
            (j['partDettesCollectives'] as num?)?.toDouble(),
        montantNet: (j['montantNet'] as num?)?.toDouble() ?? 0,
        reliquatReporte: (j['reliquatReporte'] as num?)?.toDouble() ?? 0,
        reliquatAnterieur: (j['reliquatAnterieur'] as num?)?.toDouble() ?? 0,
        modePaiement: j['modePaiement'],
        operationDecaissementId: (j['operationDecaissementId'] as num?)?.toInt(),
      );
}

/// Chauffeur que concerne un arrêté, avec son téléphone : un destinataire du
/// décompte. Servi à part du détail de l'arrêté, que l'application chauffeur
/// lit aussi — le numéro d'un chauffeur n'a pas à parvenir à ses collègues.
class ChauffeurArrete {
  final int id;

  /// Nom complet, prénom en tête. Vide si la fiche n'en porte pas.
  final String nom;
  final String? telephone;

  const ChauffeurArrete({required this.id, required this.nom, this.telephone});

  factory ChauffeurArrete.fromJson(Map<String, dynamic> j) => ChauffeurArrete(
        id: (j['id'] as num).toInt(),
        nom: (j['nom'] as String?) ?? '',
        telephone: j['telephone'] as String?,
      );
}

/// Recette annulée de la période : hors calcul, elle explique un jour non
/// réclamé.
class RecetteAnnulee {
  final DateTime? date;
  final String? chauffeurNom;
  final String? immatriculation;
  final double? montant;
  final String? motif;

  const RecetteAnnulee(
      {this.date,
      this.chauffeurNom,
      this.immatriculation,
      this.montant,
      this.motif});

  factory RecetteAnnulee.fromJson(Map<String, dynamic> j) => RecetteAnnulee(
        date: j['date'] != null ? DateTime.parse(j['date'] as String) : null,
        chauffeurNom: j['chauffeurNom'] as String?,
        immatriculation: j['immatriculation'] as String?,
        montant: (j['montant'] as num?)?.toDouble(),
        motif: j['motif'] as String?,
      );
}

/// Part [i] sur [n] d'un total, au franc ; la dernière prend le reste de la
/// division. La même règle que le décompte PDF.
double partEgale(double total, int i, int n) {
  final part = (total / n).floorToDouble();
  return i < n - 1 ? part : total - part * (n - 1);
}

/// Ce que le fonds d'un chauffeur a réglé, lu comme sur le décompte PDF : la
/// part collective est la même pour tous ceux qui ont cotisé, et ce qu'un
/// collègue a complété se lit dans [autres].
class RepartitionReglement {
  /// Réglé sur ses propres créances.
  final double sesDettes;

  /// Sa part égale des dettes collectives réglées.
  final double partCollective;

  /// Positif : réglé pour des collègues ou le véhicule. Négatif : aide reçue,
  /// faute de cotisations suffisantes pour sa part.
  final double autres;

  /// Sa part égale des dettes collectives laissées ouvertes.
  final double resteCollectif;

  const RepartitionReglement(
      {this.sesDettes = 0,
      this.partCollective = 0,
      this.autres = 0,
      this.resteCollectif = 0});

  /// [paye] est ce que son fonds a réglé hors de ses propres dettes, [part] sa
  /// part égale des [nbDettes] dettes collectives. Le calcul arrondit dette par
  /// dette : quelques francs d'écart ne sont pas une aide, ils restent dans la
  /// part.
  static ({double part, double autres}) partager(
      double paye, double part, int nbDettes, int equipe) {
    final autres = paye - part;
    return autres.abs() < nbDettes * equipe
        ? (part: paye, autres: 0)
        : (part: part, autres: autres);
  }
}

/// Arrêté de compte : en-tête + lignes snapshot + règlements. Sert aussi à l'aperçu.
class ArreteCompte {
  final int? id;
  final String perimetre; // CHAUFFEUR | VEHICULE
  final int perimetreId;
  final String? perimetreLibelle;
  final DateTime periodeDebut;
  final DateTime periodeFin;
  final DateTime? dateArrete;
  final String? reference;
  final String? statut;
  final String? motifAnnulation;
  final double totalRestitue;

  /// Solde de compte courant du périmètre après cet arrêté : > 0 reste à
  /// restituer, < 0 reste dû, 0 soldé. Null hors détail (liste/aperçu).
  final double? resteNet;
  final List<LigneArrete> lignes;
  final List<ReglementArrete> reglements;

  /// Créances laissées ouvertes, datées jusqu'à la fin de période. Vide pour
  /// les arrêtés antérieurs à ce détail.
  final List<DetteRestanteArrete> dettesRestantes;

  /// Ce que chaque chauffeur doit des dettes collectives. Vide pour les arrêtés
  /// antérieurs à ce détail.
  final List<PartCollective> partsCollectives;

  /// Mois de l'arrêté précédent, d'où viennent les dettes antérieures.
  final DateTime? precedentDebut;
  final DateTime? precedentFin;

  /// Contraventions individuelles sans conducteur connu : dues, mais pas par
  /// l'équipe du véhicule.
  final Set<int> contraventionsSansChauffeur;
  final List<RecetteAnnulee> recettesAnnulees;

  const ArreteCompte({
    this.id,
    required this.perimetre,
    required this.perimetreId,
    this.perimetreLibelle,
    required this.periodeDebut,
    required this.periodeFin,
    this.dateArrete,
    this.reference,
    this.statut,
    this.motifAnnulation,
    required this.totalRestitue,
    this.resteNet,
    required this.lignes,
    required this.reglements,
    this.dettesRestantes = const [],
    this.partsCollectives = const [],
    this.precedentDebut,
    this.precedentFin,
    this.contraventionsSansChauffeur = const {},
    this.recettesAnnulees = const [],
  });

  bool get estAnnule => statut == 'ANNULE';

  /// Un arrêté couvre des mois entiers ; les anciens portent des bornes
  /// resserrées, élargies à la lecture.
  DateTime get debutMois => DateTime(periodeDebut.year, periodeDebut.month, 1);
  DateTime get finMois => DateTime(periodeFin.year, periodeFin.month + 1, 0);

  bool estSansChauffeur(String document, int documentId, int? chauffeurId) =>
      chauffeurId == null &&
      document == 'CONTRAVENTION' &&
      contraventionsSansChauffeur.contains(documentId);

  bool _collective(LigneArrete l) =>
      l.estCollective &&
      !estSansChauffeur(l.document, l.documentId, l.chauffeurId);

  /// Ce que l'arrêté a réglé de dettes collectives. Lue sur les lignes :
  /// les arrêtés anciens n'en consignent pas la répartition.
  double get totalCollectifCompense => lignes
      .where(_collective)
      .fold(0, (s, l) => s + l.montant);

  /// Dettes collectives laissées ouvertes.
  List<DetteRestanteArrete> get dettesCollectivesRestantes =>
      dettesRestantes
          .where((d) =>
              d.estCollective &&
              !estSansChauffeur(d.document, d.documentId, d.chauffeurId))
          .toList();

  double get _resteCollectif => perimetre == 'VEHICULE'
      ? dettesCollectivesRestantes.fold(0.0, (s, d) => s + d.reste)
      : 0;

  /// Ce que [reglement] a réglé, réparti comme sur le décompte PDF.
  RepartitionReglement repartition(ReglementArrete reglement) {
    final eteintes = lignes
        .where((l) => !l.estCredit && l.chauffeurId == reglement.chauffeurId)
        .fold(0.0, (s, l) => s + l.montant);
    // Chacun éteint ses propres créances avant de financer celles des autres :
    // le surplus est allé aux dettes collectives, puis à autrui.
    final total = reglement.totalCreancesCompensees;
    final horsCollectif = total - (reglement.partDettesCollectives ?? 0);
    final sesDettes = eteintes < horsCollectif ? eteintes : horsCollectif;

    if (partsCollectives.isNotEmpty) {
      final siennes =
          partsCollectives.where((p) => p.chauffeurId == reglement.chauffeurId);
      return RepartitionReglement(
        sesDettes: sesDettes,
        partCollective: siennes.fold(0.0, (s, p) => s + p.regle),
        resteCollectif: siennes.fold(0.0, (s, p) => s + p.reste),
      );
    }

    final equipe = [
      for (final r in reglements)
        if (r.totalCotisations > 0) r.chauffeurId
    ];
    final rang = equipe.indexOf(reglement.chauffeurId);
    if (perimetre != 'VEHICULE' || rang < 0) {
      return RepartitionReglement(
          sesDettes: sesDettes, autres: total - sesDettes);
    }
    final nbDettes = {
      for (final l in lignes)
        if (_collective(l)) '${l.document}:${l.documentId}',
      for (final d in dettesCollectivesRestantes) '${d.document}:${d.documentId}',
    }.length;
    final (:part, :autres) = RepartitionReglement.partager(
        total - sesDettes,
        partEgale(totalCollectifCompense, rang, equipe.length),
        nbDettes,
        equipe.length);
    return RepartitionReglement(
      sesDettes: sesDettes,
      partCollective: part,
      autres: autres,
      // Seul à avoir cotisé, il ne doit pas pour autant tout ce qui reste.
      resteCollectif: equipe.length > 1
          ? partEgale(_resteCollectif, rang, equipe.length)
          : 0,
    );
  }

  factory ArreteCompte.fromJson(Map<String, dynamic> j) => ArreteCompte(
        id: (j['id'] as num?)?.toInt(),
        perimetre: j['perimetre'] ?? 'CHAUFFEUR',
        perimetreId: (j['perimetreId'] as num).toInt(),
        perimetreLibelle: j['perimetreLibelle'],
        periodeDebut: DateTime.parse(j['periodeDebut'] as String),
        periodeFin: DateTime.parse(j['periodeFin'] as String),
        dateArrete: j['dateArrete'] != null
            ? DateTime.parse(j['dateArrete'] as String)
            : null,
        reference: j['reference'],
        statut: j['statut'],
        motifAnnulation: j['motifAnnulation'],
        totalRestitue: (j['totalRestitue'] as num?)?.toDouble() ?? 0,
        resteNet: (j['resteNet'] as num?)?.toDouble(),
        lignes: ((j['lignes'] as List?) ?? [])
            .map((e) => LigneArrete.fromJson(e as Map<String, dynamic>))
            .toList(),
        reglements: ((j['reglements'] as List?) ?? [])
            .map((e) => ReglementArrete.fromJson(e as Map<String, dynamic>))
            .toList(),
        dettesRestantes: ((j['dettesRestantes'] as List?) ?? [])
            .map((e) => DetteRestanteArrete.fromJson(e as Map<String, dynamic>))
            .toList(),
        partsCollectives: ((j['partsCollectives'] as List?) ?? [])
            .map((e) => PartCollective.fromJson(e as Map<String, dynamic>))
            .toList(),
        precedentDebut: j['precedentDebut'] != null
            ? DateTime.parse(j['precedentDebut'] as String)
            : null,
        precedentFin: j['precedentFin'] != null
            ? DateTime.parse(j['precedentFin'] as String)
            : null,
        contraventionsSansChauffeur: {
          for (final id in (j['contraventionsSansChauffeur'] as List?) ?? [])
            (id as num).toInt()
        },
        recettesAnnulees: ((j['recettesAnnulees'] as List?) ?? [])
            .map((e) => RecetteAnnulee.fromJson(e as Map<String, dynamic>))
            .toList(),
      );
}
