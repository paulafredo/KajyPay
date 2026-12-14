package mg.kajypay.app

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Construit l'ecran "Documentation de l'API" : sections titre + description
 * + bloc de code monospace. L'URL de base affichee est celle configuree.
 */
object Docs {

    const val GITHUB_URL = "https://github.com/paulafredo/KajyPay"

    private data class Section(val title: String, val desc: String, val code: String)

    private fun sections(base: String) = listOf(
        Section(
            "GET /verify — vérifier un paiement",
            "Ton site vérifie qu'un paiement existe (montant + référence recommandés).",
            "curl \"$base/verify?operator=TELMA_MVOLA&amount=4150&reference=12597480761\" \\\n" +
                "  -H \"Authorization: Bearer CLE_API\"\n\n" +
                "→ { \"success\": true, \"found\": true, \"status\": \"UNUSED\",\n" +
                "    \"transaction\": { \"amount\": 4150, \"reference\": \"...\", ... } }"
        ),
        Section(
            "POST /transactions/consume — verrouiller un paiement",
            "Marque le paiement UTILISÉ et le lie à une commande. Refuse le double usage (409).",
            "curl -X POST \"$base/transactions/consume\" \\\n" +
                "  -H \"Authorization: Bearer CLE_API\" -H \"Content-Type: application/json\" \\\n" +
                "  -d '{\"operator\":\"TELMA_MVOLA\",\"reference\":\"12597480761\",\"order_id\":\"CMD-1001\"}'"
        ),
        Section(
            "GET /transactions — liste + recherche",
            "Filtres : q (réf/numéro/nom), from/to (dates ISO), operator, status, limit, skip.",
            "curl \"$base/transactions?q=0345&from=2026-12-01&limit=50\" \\\n" +
                "  -H \"Authorization: Bearer CLE_API\""
        ),
        Section(
            "GET /stats et /stats/daily — statistiques",
            "Totaux du jour + globaux, et totaux par jour (fuseau de Madagascar).",
            "curl \"$base/stats\" -H \"Authorization: Bearer CLE_API\"\n" +
                "curl \"$base/stats/daily?days=7\" -H \"Authorization: Bearer CLE_API\""
        ),
        Section(
            "POST /webhook/sms — réservé au téléphone",
            "Utilisé par cette app. Exige en plus la signature anti-falsification :\n" +
                "X-Timestamp (epoch ms) et X-Signature = HMAC-SHA256(CLE, \"timestamp.corps\").",
            "POST $base/webhook/sms\n" +
                "{ \"sender\": \"MVola\", \"body\": \"<SMS brut>\", \"device_id\": \"phone-01\" }"
        ),
        Section(
            "Opérateurs & statuts",
            "operator : TELMA_MVOLA | AIRTEL | ORANGE.  status : UNUSED (reçu, disponible) " +
                "| USED (déjà lié à une commande).  Montants en Ariary, entiers.",
            "Erreurs : 401 clé/signature invalide · 409 déjà utilisé · 400 requête invalide"
        ),
    )

    fun populate(ctx: Context, container: LinearLayout) {
        container.removeAllViews()
        val base = Config.serverUrl(ctx).ifEmpty { "https://kajy-pay.vercel.app" }
        val textColor = ContextCompat.getColor(ctx, R.color.text)
        val mutedColor = ContextCompat.getColor(ctx, R.color.muted)
        val accent = ContextCompat.getColor(ctx, R.color.accent)
        val codeBg = ContextCompat.getColor(ctx, R.color.bg)
        val pad = (12 * ctx.resources.displayMetrics.density).toInt()

        for (s in sections(base)) {
            container.addView(TextView(ctx).apply {
                text = s.title
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, pad + pad / 2, 0, 0)
            })
            container.addView(TextView(ctx).apply {
                text = s.desc
                setTextColor(mutedColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, pad / 3, 0, pad / 2)
            })
            container.addView(TextView(ctx).apply {
                text = s.code
                typeface = Typeface.MONOSPACE
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setBackgroundColor(codeBg)
                setPadding(pad, pad, pad, pad)
                setTextIsSelectable(true)
            })
        }
    }
}
