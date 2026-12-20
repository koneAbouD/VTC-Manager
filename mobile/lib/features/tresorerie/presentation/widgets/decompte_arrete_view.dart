import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

import '../../../../core/theme/app_colors.dart';
import '../../domain/entities/compte_courant.dart';
import '../../domain/entities/decompte_arrete.dart';

/// Les dettes que l'écran de saisie laisse cocher dans le décompte.
class SelectionDecompte {
  final List<LigneArrete> lignes;
  final bool Function(LigneArrete) estCochee;
  final void Function(LigneArrete, bool) basculer;
  const SelectionDecompte(
      {required this.lignes, required this.estCochee, required this.basculer});
}

const _libellesDocument = {
  'RECETTE': 'Recette',
  'PENALITE': 'Pénalité',
  'CONTRAVENTION': 'Contravention',
};

const _largeurMontant = 62.0;
const _largeurCase = 30.0;
const _largeurEtat = 20.0;
const _largeurDate = 92.0;

/// Le décompte d'un arrêté à l'écran, sur le modèle du PDF : cotisations jour
/// par jour, dettes en trois groupes, recettes annulées, décompte par chauffeur.
///
/// Deux écarts, dictés par la largeur d'un téléphone : la date et le chauffeur
/// d'une dette tiennent sous son type, et le décompte met les chauffeurs en
/// colonnes — l'opération s'y lit de haut en bas.
///
/// Avec une [selection], les dettes se cochent ; [arrete] est alors ce que la
/// sélection donne.
class DecompteArreteView extends StatelessWidget {
  final ArreteCompte arrete;
  final SelectionDecompte? selection;
  const DecompteArreteView({super.key, required this.arrete, this.selection});

  static final _montant = NumberFormat('#,##0', 'fr_FR');
  static final _date = DateFormat('dd/MM/yyyy');
  static final _jour = DateFormat('EEE dd/MM/yyyy', 'fr_FR');

  static String _fmt(double v) => _montant.format(v);

  bool get _parVehicule => arrete.perimetre == 'VEHICULE';

  String _tiers(String? chauffeur, String? plaque) {
    final v = _parVehicule ? chauffeur : plaque;
    return v == null || v.trim().isEmpty ? '—' : v;
  }

  @override
  Widget build(BuildContext context) {
    final decompte = DecompteArrete.de(arrete);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _section('1. Cotisations versées', _cotisations()),
        _section('2. Dettes', _dettes(decompte)),
        _section('3. Recettes annulées', _recettesAnnulees()),
        if (decompte.parts.isNotEmpty)
          _section(
              decompte.parts.length > 1
                  ? '4. Décompte par chauffeur'
                  : '4. Décompte',
              [_decompte(decompte)]),
        for (final n in _notes(decompte)) _note(n),
      ],
    );
  }

  // ── 1. Cotisations ────────────────────────────────────────────────────────

  /// Chaque jour de la période, versé ou non : c'est le jour vide que le
  /// chauffeur conteste.
  List<Widget> _cotisations() {
    final lignes = arrete.lignes.where((l) => l.estCredit).toList();
    if (lignes.isEmpty) return [_vide('Aucune cotisation sur la période.')];

    final parJour = <DateTime?, List<LigneArrete>>{};
    for (final l in lignes) {
      final d = l.dateDocument;
      (parJour[d == null ? null : DateTime(d.year, d.month, d.day)] ??= [])
          .add(l);
    }
    // Sans cotisation retenue, la période est celle demandée : parfois un siècle.
    if (lignes.any((l) => l.dateDocument != null)) {
      final fin = arrete.finMois;
      for (var j = arrete.debutMois;
          !j.isAfter(fin);
          j = DateTime(j.year, j.month, j.day + 1)) {
        parJour.putIfAbsent(j, () => const []);
      }
    }
    final loin = DateTime(9999);
    final jours = parJour.keys.toList()
      ..sort((a, b) => (a ?? loin).compareTo(b ?? loin));

    final n = lignes.length;
    return [
      _entete('Date', ['Montant'],
          milieu: _parVehicule ? 'Chauffeur' : 'Véhicule',
          decale: false,
          retrait: _largeurEtat),
      for (final j in jours)
        if (parJour[j]!.isEmpty)
          _ligneCotisation(j, 'Pas de cotisation versée ce jour', null)
        else
          for (final l in parJour[j]!)
            _ligneCotisation(
                j, _tiers(l.chauffeurNom, l.immatriculation), l.montant),
      _total('Total des cotisations ($n versement${n > 1 ? 's' : ''})',
          [lignes.fold(0.0, (s, l) => s + l.montant)]),
    ];
  }

  /// Une ligne par cotisation : coche verte quand elle est versée, croix rouge
  /// quand le jour est vide. C'est un constat, rien ne s'y coche.
  Widget _ligneCotisation(DateTime? jour, String tiers, double? montant) {
    final vide = montant == null;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(children: [
        SizedBox(
            width: _largeurEtat,
            child: Align(
                alignment: Alignment.centerLeft,
                child: Icon(vide ? Icons.cancel : Icons.check_circle,
                    size: 14,
                    semanticLabel: vide ? 'Non versée' : 'Versée',
                    color: vide ? AppColors.error : AppColors.positive))),
        SizedBox(
            width: _largeurDate,
            child: _uneLigne(jour == null ? '—' : _jour.format(jour),
                TextStyle(fontSize: 11.5, color: AppColors.dark))),
        Expanded(
            child: _uneLigne(
                tiers,
                TextStyle(
                    fontSize: vide ? 11 : 11.5,
                    fontStyle: vide ? FontStyle.italic : null,
                    color: vide ? AppColors.hint : AppColors.dark))),
        if (!vide) _cellule(_fmt(montant)),
      ]),
    );
  }

  /// Un texte trop long rapetisse plutôt que de passer à la ligne.
  Widget _uneLigne(String texte, TextStyle style) => FittedBox(
      fit: BoxFit.scaleDown,
      alignment: Alignment.centerLeft,
      child: Text(texte, maxLines: 1, style: style));

  // ── 2. Dettes ─────────────────────────────────────────────────────────────

  List<Widget> _dettes(DecompteArrete d) {
    if (d.anterieures.isEmpty &&
        d.collectives.isEmpty &&
        d.individuelles.isEmpty) {
      return [_vide('Aucune dette sur la période.')];
    }
    final precedent = arrete.precedentDebut == null || arrete.precedentFin == null
        ? ''
        : ' : arrêté du ${_date.format(arrete.precedentDebut!)} au '
            '${_date.format(arrete.precedentFin!)}';
    return [
      _entete('Dette', ['Montant', 'Compensé', 'Reste dû']),
      ..._groupe('Antérieures$precedent', d.anterieures),
      if (d.collectives.isNotEmpty)
        ..._groupe('Collectives', d.collectives, nommerCollectives: false),
      ..._groupe('Individuelles', d.individuelles),
      _total(
          _parVehicule ? 'Total des dettes' : 'Total des dettes du chauffeur',
          _sommes(d.dettesComptees)),
      if (!_parVehicule && d.collectives.isNotEmpty)
        _note('Les dettes collectives se règlent à l\'arrêté par véhicule : '
            'elles ne sont pas déduites ici.'),
    ];
  }

  static List<double> _sommes(List<DetteDecompte> dettes) => [
        dettes.fold(0.0, (s, d) => s + d.montant),
        dettes.fold(0.0, (s, d) => s + d.compense),
        dettes.fold(0.0, (s, d) => s + d.reste),
      ];

  List<Widget> _groupe(String titre, List<DetteDecompte> dettes,
      {bool nommerCollectives = true}) {
    final cochables = {
      for (final l in selection?.lignes ?? const <LigneArrete>[])
        if (!l.estCredit) '${l.document}:${l.documentId}': l
    };
    return [
      Container(
        margin: const EdgeInsets.only(top: 6, bottom: 2),
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
        color: AppColors.grey100,
        child: Text(titre,
            style: TextStyle(
                fontSize: 11.5,
                fontWeight: FontWeight.w700,
                color: AppColors.dark)),
      ),
      if (dettes.isEmpty) _vide('Aucune'),
      for (final d in dettes)
        _cochable(
          cochables['${d.document}:${d.documentId}'],
          _rangeeMontants(
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(_libellesDocument[d.document] ?? d.document,
                    style: TextStyle(fontSize: 11.5, color: AppColors.dark)),
                Text(
                    [
                      d.date == null ? '—' : _date.format(d.date!),
                      if (d.sansChauffeur)
                        'Sans chauffeur'
                      else if (!_parVehicule || !d.collective)
                        _tiers(d.chauffeurNom, d.immatriculation)
                      else if (nommerCollectives)
                        'Dette collective',
                    ].join('\n'),
                    style: TextStyle(fontSize: 10.5, color: AppColors.label)),
              ],
            ),
            [d.montant, d.compense, d.reste],
          ),
        ),
      // Le sous-total d'une seule dette ne ferait que la répéter.
      if (dettes.length > 1)
        _rangeeMontants(_gras('Sous-total'), _sommes(dettes), gras: true),
    ];
  }

  // ── 3. Recettes annulées ──────────────────────────────────────────────────

  List<Widget> _recettesAnnulees() {
    final debut = arrete.debutMois;
    final fin = arrete.finMois;
    final recettes = [
      if (arrete.lignes.any((l) => l.estCredit))
        for (final r in arrete.recettesAnnulees)
          if (r.date == null || !r.date!.isBefore(debut) && !r.date!.isAfter(fin))
            r
    ];
    if (recettes.isEmpty) {
      return [_vide('Aucune recette annulée sur la période.')];
    }
    return [
      _entete('Date', ['Montant'],
          milieu: _parVehicule ? 'Chauffeur' : 'Véhicule', decale: false),
      for (final r in recettes)
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 3),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            SizedBox(
                width: _largeurDate,
                child: Text(r.date == null ? '—' : _date.format(r.date!),
                    style: TextStyle(fontSize: 11.5, color: AppColors.dark))),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(_tiers(r.chauffeurNom, r.immatriculation),
                      style: TextStyle(fontSize: 11.5, color: AppColors.dark)),
                  Text('Motif : ${r.motif ?? '—'}',
                      style: TextStyle(fontSize: 10.5, color: AppColors.label)),
                ],
              ),
            ),
            _cellule(r.montant == null ? '—' : _fmt(r.montant!)),
          ]),
        ),
      _note('Une recette annulée n\'est pas due : elle n\'entre pas dans le '
          'décompte.'),
    ];
  }

  // ── 4. Décompte ───────────────────────────────────────────────────────────

  Widget _decompte(DecompteArrete d) {
    final parts = d.parts;
    final avecTotal = parts.length > 1;
    final verse = arrete.id == null ? '= À verser' : '= Versé';

    TableRow rangee(String titre, double Function(PartChauffeur) valeur,
        {bool gras = false, Color? couleur, Color? fond}) {
      final valeurs = parts.map(valeur).toList();
      return TableRow(
        decoration: BoxDecoration(color: fond),
        children: [
          _case(titre, gras: gras, gauche: true),
          for (final v in valeurs) _case(_fmt(v), gras: gras, couleur: couleur),
          if (avecTotal)
            _case(_fmt(valeurs.fold(0.0, (s, v) => s + v)),
                gras: true, couleur: couleur),
        ],
      );
    }

    final deductions = <(String, double Function(PartChauffeur))>[
      ('– Antérieures', (p) => p.anterieures),
      ('– Collectives', (p) => p.collectives),
      ('– Individuelles', (p) => p.individuelles),
      ('– Autres', (p) => p.autres),
      // Toujours là, même nulles : on s'attend à les lire dans le calcul.
    ].where((l) =>
        l.$1 == '– Individuelles' || parts.any((p) => l.$2(p) != 0));

    final colonnes = parts.length + (avecTotal ? 1 : 0);
    const libelle = 88.0;
    final table = Table(
      columnWidths: const {0: FixedColumnWidth(libelle)},
      defaultVerticalAlignment: TableCellVerticalAlignment.middle,
      children: [
        TableRow(
          decoration: BoxDecoration(
              border: Border(bottom: BorderSide(color: AppColors.hint, width: 0.6))),
          children: [
            _case('Chauffeur', gras: true, gauche: true),
            for (final p in parts) _case(p.nom, gras: true, nom: true),
            if (avecTotal) _case('Total de l\'arrêté', gras: true, nom: true),
          ],
        ),
        rangee('Cotisations', (p) => p.cotisations),
        for (final (titre, valeur) in deductions) rangee(titre, valeur),
        rangee(verse, (p) => p.verse,
            gras: true, couleur: AppColors.positive, fond: AppColors.grey100),
        rangee('Reste dû', (p) => p.reste,
            gras: true, couleur: AppColors.error),
      ],
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        LayoutBuilder(builder: (context, c) {
          final largeur = math.max(c.maxWidth, libelle + 52 * colonnes);
          return SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: SizedBox(width: largeur, child: table),
          );
        }),
        _note('Montants en FCFA. Cotisations moins dettes : s\'il en reste, on le '
            'verse au chauffeur ; s\'il en manque, c\'est son reste dû, reporté '
            'sur l\'arrêté suivant.'),
        if (parts.any((p) => p.autres != 0))
          _note('Autres : ce que ce chauffeur a réglé pour un collègue ou pour '
              'le véhicule.'),
        if (parts.any((p) => p.autres < 0))
          _note('Un montant négatif est l\'aide reçue d\'un collègue, faute de '
              'cotisations suffisantes.'),
      ],
    );
  }

  Widget _case(String texte,
      {bool gras = false, bool gauche = false, bool nom = false, Color? couleur}) {
    final contenu = Text(texte,
        maxLines: nom ? 3 : 1,
        textAlign: gauche ? TextAlign.left : TextAlign.right,
        style: TextStyle(
            fontSize: nom ? 9.5 : 11.5,
            fontWeight: gras ? FontWeight.w700 : FontWeight.w500,
            color: couleur ?? AppColors.dark));
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 4),
      child: nom
          ? contenu
          : FittedBox(
              fit: BoxFit.scaleDown,
              alignment: gauche ? Alignment.centerLeft : Alignment.centerRight,
              child: contenu),
    );
  }

  List<String> _notes(DecompteArrete d) {
    final collectives = d.aDesCollectives && _parVehicule;
    return [
      'Les cotisations sont un dépôt gardé pour le chauffeur : elles règlent ses '
          'dettes, et le surplus lui est versé.',
      collectives
          ? 'Elles règlent d\'abord les dettes antérieures, puis les collectives, '
              'puis les individuelles.'
          : 'Elles règlent d\'abord les dettes antérieures, puis les autres, de la '
              'plus ancienne à la plus récente.',
      'Le montant d\'une dette est ce qu\'il restait à payer avant l\'arrêté.',
      if (collectives)
        'Les dettes collectives se partagent à parts égales entre les chauffeurs.',
    ];
  }

  // ── Commun ────────────────────────────────────────────────────────────────

  Widget _section(String titre, List<Widget> contenu) => Container(
        margin: const EdgeInsets.only(bottom: 12),
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
            color: AppColors.surface,
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: AppColors.border, width: 0.8)),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(titre,
                style: TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: AppColors.dark)),
            const SizedBox(height: 8),
            ...contenu,
          ],
        ),
      );

  /// Place de la case à cocher, réservée partout pour que les colonnes tombent
  /// d'aplomb.
  Widget _decale(Widget enfant) => selection == null
      ? enfant
      : Padding(
          padding: const EdgeInsets.only(left: _largeurCase), child: enfant);

  Widget _cochable(LigneArrete? ligne, Widget enfant) {
    final s = selection;
    final contenu = Padding(
        padding: const EdgeInsets.symmetric(vertical: 3), child: enfant);
    if (s == null || ligne == null) return _decale(contenu);
    final cochee = s.estCochee(ligne);
    return InkWell(
      onTap: () => s.basculer(ligne, !cochee),
      child: Row(children: [
        SizedBox(
          width: _largeurCase,
          child: Checkbox(
            value: cochee,
            onChanged: (v) => s.basculer(ligne, v ?? false),
            visualDensity: VisualDensity.compact,
            materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
          ),
        ),
        Expanded(child: Opacity(opacity: cochee ? 1 : 0.5, child: contenu)),
      ]),
    );
  }

  Widget _entete(String premier, List<String> montants,
      {String? milieu, bool decale = true, double retrait = 0}) {
    final rangee = Row(children: [
      SizedBox(width: retrait),
      if (milieu != null) SizedBox(width: _largeurDate, child: _gras(premier)),
      Expanded(child: _gras(milieu ?? premier)),
      for (final m in montants) _cellule(m, gras: true),
    ]);
    return Container(
        padding: const EdgeInsets.only(bottom: 4),
        decoration: BoxDecoration(
            border:
                Border(bottom: BorderSide(color: AppColors.hint, width: 0.6))),
        child: decale ? _decale(rangee) : rangee);
  }

  Widget _total(String libelle, List<double> montants) => Container(
        margin: const EdgeInsets.only(top: 6),
        color: AppColors.grey200,
        child: _rangeeMontants(_gras(libelle), montants, gras: true),
      );

  Widget _rangeeMontants(Widget gauche, List<double> montants,
          {bool gras = false}) =>
      Padding(
        padding: EdgeInsets.symmetric(vertical: gras ? 5 : 0),
        child: Row(children: [
          Expanded(
              child: Padding(
                  padding: const EdgeInsets.only(left: 6), child: gauche)),
          for (final (i, m) in montants.indexed)
            _cellule(_fmt(m), gras: gras || i == 2 && m > 0),
        ]),
      );

  Widget _cellule(String texte, {bool gras = false}) => Container(
        width: _largeurMontant,
        padding: const EdgeInsets.only(left: 6, right: 3),
        child: FittedBox(
          fit: BoxFit.scaleDown,
          alignment: Alignment.centerRight,
          child: Text(texte,
              style: TextStyle(
                  fontSize: 11.5,
                  fontWeight: gras ? FontWeight.w700 : FontWeight.w500,
                  color: AppColors.dark)),
        ),
      );

  Widget _gras(String texte) => Text(texte,
      style: TextStyle(
          fontSize: 11.5, fontWeight: FontWeight.w700, color: AppColors.dark));

  Widget _vide(String texte) => Padding(
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
        child: Text(texte,
            style: TextStyle(
                fontSize: 11.5,
                fontStyle: FontStyle.italic,
                color: AppColors.hint)),
      );

  Widget _note(String texte) => Padding(
        padding: const EdgeInsets.only(top: 4),
        child: Text(texte,
            style: TextStyle(
                fontSize: 10.5, color: AppColors.hint, height: 1.3)),
      );
}
