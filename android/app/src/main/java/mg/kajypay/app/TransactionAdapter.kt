package mg.kajypay.app

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import mg.kajypay.app.databinding.ItemTransactionBinding
import java.text.NumberFormat
import java.util.Locale

class TransactionAdapter : RecyclerView.Adapter<TransactionAdapter.VH>() {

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
        holder.b.amount.text = "${nf.format(t.amount)} Ar"

        val name = t.senderName?.takeIf { it.isNotBlank() && it != "null" }
        val num = t.senderMsisdn?.takeIf { it.isNotBlank() && it != "null" }
        holder.b.who.text = listOfNotNull(name, num).joinToString(" - ")
            .ifEmpty { ctx.getString(R.string.unknown_sender) }

        val op = when (t.operator) {
            "TELMA_MVOLA" -> "MVola"
            "AIRTEL" -> "Airtel"
            "ORANGE" -> "Orange"
            else -> t.operator
        }
        val time = t.txTime?.take(16)?.replace("T", " ") ?: ""
        holder.b.meta.text = "$op - Ref ${t.reference}  $time".trim()

        val used = t.status == "USED"
        holder.b.status.text =
            ctx.getString(if (used) R.string.status_used else R.string.status_received)
        holder.b.status.background.setTint(
            if (used) Color.parseColor("#5F6368") else Color.parseColor("#1E8E3E")
        )
    }
}
