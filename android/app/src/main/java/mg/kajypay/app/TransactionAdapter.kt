package mg.kajypay.app

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import mg.kajypay.app.databinding.ItemTransactionBinding
import java.text.NumberFormat
import java.util.Locale

class TransactionAdapter(
    private val onClick: (Tx) -> Unit = {}
) : RecyclerView.Adapter<TransactionAdapter.VH>() {

    private val items = ArrayList<Tx>()
    private val nf = NumberFormat.getInstance(Locale.FRANCE)

    fun submit(list: List<Tx>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    inner class VH(val b: ItemTransactionBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemTransactionBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(b)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val t = items[position]
        val ctx = holder.itemView.context

        // Operateur : nom + couleur
        val (opLabel, opColor) = when (t.operator) {
            "TELMA_MVOLA" -> "MVola" to R.color.op_mvola
            "AIRTEL" -> "Airtel Money" to R.color.op_airtel
            "ORANGE" -> "Orange Money" to R.color.op_orange
            else -> t.operator to R.color.muted
        }
        val color = ContextCompat.getColor(ctx, opColor)
        holder.b.opName.text = opLabel
        holder.b.opName.setTextColor(color)
        holder.b.opDot.background.setTint(color)

        // Montant
        holder.b.amount.text = "+${nf.format(t.amount)} Ar"

        // Reference
        holder.b.ref.text = t.reference

        // Expediteur
        val name = t.senderName?.takeIf { it.isNotBlank() && it != "null" }
        val num = t.senderMsisdn?.takeIf { it.isNotBlank() && it != "null" }
        val who = listOfNotNull(name, num).joinToString(" - ")
            .ifEmpty { ctx.getString(R.string.unknown_sender) }
        holder.b.who.text = ctx.getString(R.string.from_label, who)

        // Heure
        holder.b.time.text = t.txTime?.take(16)?.replace("T", " ") ?: ""

        // Statut
        val used = t.status == "USED"
        holder.b.status.text =
            ctx.getString(if (used) R.string.status_used else R.string.status_received)
        holder.b.status.background.setTint(
            ContextCompat.getColor(ctx, if (used) R.color.used else R.color.ok)
        )

        holder.b.root.setOnClickListener { onClick(t) }
    }
}
