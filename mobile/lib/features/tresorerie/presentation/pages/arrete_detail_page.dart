import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../core/theme/app_colors.dart';
import '../../../../core/utils/bytes_downloader.dart';
import '../../../../core/utils/currency_formatter.dart';
import '../../../../core/utils/envoi_pdf_whatsapp.dart';
import '../../../../core/widgets/app_header.dart';
import '../../../../core/widgets/detail_premium.dart' show PremiumButton;
import '../../../../core/widgets/envoi_recus_sheet.dart';
import '../../../../core/widgets/motif_annulation_dialog.dart';
import '../../domain/entities/compte_courant.dart';
import '../envoi_decompte_arrete.dart';
import '../providers/tresorerie_providers.dart';
import '../widgets/decompte_arrete_view.dart';
import 'arretes_history_page.dart' show fmtDate;

/// Détail d'un arrêté, présenté comme son décompte PDF. Permet le
/// téléchargement du décompte PDF, son envoi par WhatsApp aux chauffeurs que
/// l'arrêté concerne, et l'annulation (avec motif).
class ArreteDetailPage extends ConsumerWidget {
  final int id;
  const ArreteDetailPage({super.key, required this.id});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final async = ref.watch(arreteDetailProvider(id));
    final arrete = async.valueOrNull;
    final annulable = arrete != null && arrete.statut == 'VALIDE';
    // Les destinataires du décompte se chargent avec la page : la feuille
    // d'envoi s'ouvre alors sans attendre le réseau.
    ref.watch(chauffeursArreteProvider(id));

    return Scaffold(
      appBar: AppHeader(
        title: 'Détail de l\'arrêté',
        // Les actions n'apparaissent qu'une fois l'arrêté chargé : un bouton
        // inerte pendant le chargement ne se distingue pas d'un bouton actif.
        action: arrete == null
            ? null
            : Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  AppHeaderAction(
                    icon: Icons.picture_as_pdf_outlined,
                    onTap: () => _telechargerPdf(context, ref),
                  ),
                  if (annulable) ...[
                    const SizedBox(width: 6),
                    AppHeaderAction(
                      icon: Icons.cancel_outlined,
                      onTap: () => _annuler(context, ref),
                    ),
                  ],
                ],
              ),
      ),
      body: async.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (e, _) => Center(
            child: Text('Impossible de charger l\'arrêté',
                style: TextStyle(color: AppColors.grey600))),
        data: (a) {
          final concernes = chauffeursConcernes(a).length;
          return ListView(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 100),
            children: [
              _Entete(arrete: a),
              // Un arrêté annulé n'atteste plus rien : son décompte ne part pas.
              if (!a.estAnnule && concernes > 0) ...[
                const SizedBox(height: 12),
                PremiumButton(
                  label: concernes > 1
                      ? 'Envoyer le décompte aux chauffeurs'
                      : 'Envoyer le décompte au chauffeur',
                  icon: Icons.send_outlined,
                  color: AppColors.success,
                  filled: false,
                  onPressed: () => _envoyerDecompte(context, ref, a),
                ),
              ],
              const SizedBox(height: 16),
              DecompteArreteView(arrete: a),
              const SizedBox(height: 12),
              _Complements(arrete: a),
            ],
          );
        },
      ),
    );
  }

  /// Fait parvenir le décompte aux chauffeurs que l'arrêté concerne, par
  /// WhatsApp : une conversation à la fois, depuis une feuille qui retient qui
  /// a déjà été servi. Rien n'est enregistré côté serveur — c'est le guichetier
  /// qui envoie, et rien ne revient le confirmer.
  Future<void> _envoyerDecompte(
      BuildContext context, WidgetRef ref, ArreteCompte arrete) async {
    final datasource = ref.read(tresorerieDatasourceProvider);
    final List<ChauffeurArrete> contacts;
    try {
      contacts = await ref.read(chauffeursArreteProvider(id).future);
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: Text('Chauffeurs de l\'arrêté introuvables : $e'),
            backgroundColor: AppColors.error));
      }
      return;
    }
    if (!context.mounted) return;

    final envoi = EnvoiDecompte(
        arrete: arrete, telecharger: () => datasource.getArretePdf(id));
    await showEnvoiWhatsAppSheet<DestinataireDecompte>(
      context,
      titre: 'Envoyer le décompte',
      consigne: 'Pour chaque chauffeur, le décompte PDF est enregistré et '
          'WhatsApp s\'ouvre sur sa conversation, message prêt : '
          'joignez le PDF avec 📎, puis envoyez.',
      consigneTerminee:
          'Le décompte a été ouvert dans WhatsApp pour chaque chauffeur.',
      preparation: 'Préparation du décompte PDF…',
      destinataires: destinatairesDecompte(arrete, contacts),
      envoyer: (destinataire) async {
        final issue = await envoi.envoyer(destinataire);
        return switch (issue) {
          PdfIndisponible(:final motif) => motif,
          PdfEnregistre(conversationOuverte: false) =>
            "Décompte enregistré, mais WhatsApp n'a pas pu être ouvert sur cet appareil.",
          _ => null,
        };
      },
    );
  }

  Future<void> _telechargerPdf(BuildContext context, WidgetRef ref) async {
    try {
      final bytes =
          await ref.read(tresorerieDatasourceProvider).getArretePdf(id);
      final path = await downloadBytesFile(
          bytes, 'decompte_arrete_$id.pdf', 'application/pdf');
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: Text('Décompte téléchargé${path != null ? '\n$path' : ''}')));
      }
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Échec du téléchargement : $e')));
      }
    }
  }

  Future<void> _annuler(BuildContext context, WidgetRef ref) async {
    final motif = await showMotifAnnulationDialog(
      context,
      titre: 'Annuler l\'arrêté ?',
      message: 'Toutes les écritures de cet arrêté seront contre-passées : '
          'créances rouvertes, restitution annulée, cotisations rendues. '
          'Indiquez le motif.',
    );
    if (motif == null) return;
    try {
      await ref.read(tresorerieDatasourceProvider).annulerArrete(id, motif);
      // L'annulation rouvre des créances, rend des cotisations au fonds et
      // remet le versement en caisse : les mêmes vues qu'à la création sont
      // périmées, comptes courants compris.
      ref.invalidate(arreteDetailProvider(id));
      ref.invalidate(arretesProvider);
      ref.invalidate(comptesCourantsProvider);
      ref.invalidate(balanceAgeeProvider);
      ref.invalidate(balanceAgeeVehiculeProvider);
      ref.invalidate(creancesChauffeurProvider);
      ref.invalidate(creancesVehiculeProvider);
      ref.invalidate(releveChauffeurProvider);
      ref.invalidate(tresorerieSummaryProvider);
      ref.invalidate(bilanProvider);
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(const SnackBar(content: Text('Arrêté annulé')));
      }
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Annulation refusée : $e')));
      }
    }
  }
}

class _Entete extends StatelessWidget {
  final ArreteCompte arrete;
  const _Entete({required this.arrete});
  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
          color: AppColors.primaryTint, borderRadius: BorderRadius.circular(14)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(arrete.reference ?? 'Arrêté #${arrete.id}',
              style: TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.w700,
                  color: AppColors.primaryDark)),
          const SizedBox(height: 4),
          Text(
              '${arrete.perimetre == 'VEHICULE' ? 'Véhicule' : 'Chauffeur'}'
              '${arrete.perimetreLibelle != null ? ' · ${arrete.perimetreLibelle}' : ''}',
              style: TextStyle(fontSize: 12.5, color: AppColors.primaryDark)),
          const SizedBox(height: 2),
          Text(
              'Période ${fmtDate(arrete.debutMois)} → ${fmtDate(arrete.finMois)}'
              ' · arrêté le ${fmtDate(arrete.dateArrete)}',
              style: TextStyle(fontSize: 12, color: AppColors.primaryDark)),
          if (arrete.estAnnule) ...[
            const SizedBox(height: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
              decoration: BoxDecoration(
                  color: AppColors.errorTint,
                  borderRadius: BorderRadius.circular(8)),
              child: Text(
                  'ARRÊTÉ ANNULÉ'
                  '${arrete.motifAnnulation != null ? ' — ${arrete.motifAnnulation}' : ''}',
                  style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: Colors.red.shade900)),
            ),
          ],
        ],
      ),
    );
  }
}

/// Ce que l'écran dit en plus du PDF : comment le versement a été fait, et où
/// en est le compte aujourd'hui.
class _Complements extends StatelessWidget {
  final ArreteCompte arrete;
  const _Complements({required this.arrete});

  @override
  Widget build(BuildContext context) {
    final modes = {
      for (final r in arrete.reglements)
        if (r.aRestitution && r.modePaiement != null)
          r.modePaiement == 'MOBILE_MONEY' ? 'Mobile Money' : 'Espèces'
    };
    // Le compte AUJOURD'HUI, pas à la date de l'arrêté : des cotisations ou des
    // dettes ont pu naître depuis.
    final reste = arrete.resteNet;
    return Column(
      children: [
        if (modes.isNotEmpty)
          _row('Mode de versement', modes.join(', '), AppColors.dark),
        if (reste != null)
          _row(
              'Situation du compte à ce jour',
              reste == 0
                  ? 'Compte soldé'
                  : '${CurrencyFormatter.format(reste.abs())} '
                      '${reste > 0 ? 'à rendre' : 'encore dus'}',
              reste > 0
                  ? AppColors.positive
                  : reste < 0
                      ? AppColors.error
                      : AppColors.hint),
      ],
    );
  }

  Widget _row(String label, String valeur, Color couleur) => Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 4),
        child: Row(
          children: [
            Expanded(
                child: Text(label,
                    style: TextStyle(fontSize: 12.5, color: AppColors.label))),
            Text(valeur,
                style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w600,
                    color: couleur)),
          ],
        ),
      );
}
