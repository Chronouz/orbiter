package com.skripsi.orbiter.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.skripsi.orbiter.R

class ChatAdapter(private val messages: MutableList<ChatMessage> = mutableListOf()) :
    RecyclerView.Adapter<ChatAdapter.ChatViewHolder>() {

    class ChatViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val layoutUser: LinearLayout = itemView.findViewById(R.id.layout_user_msg)
        val tvUserText: TextView = itemView.findViewById(R.id.tv_user_text)
        val layoutAgent: LinearLayout = itemView.findViewById(R.id.layout_agent_msg)
        val tvAgentText: TextView = itemView.findViewById(R.id.tv_agent_text)
        val tvAgentTelemetry: TextView = itemView.findViewById(R.id.tv_agent_telemetry)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chat_message, parent, false)
        return ChatViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        val msg = messages[position]
        if (msg.isUser) {
            holder.layoutUser.visibility = View.VISIBLE
            holder.layoutAgent.visibility = View.GONE
            holder.tvUserText.text = msg.text
        } else {
            holder.layoutUser.visibility = View.GONE
            holder.layoutAgent.visibility = View.VISIBLE
            holder.tvAgentText.text = msg.text
            if (!msg.telemetry.isNullOrEmpty()) {
                holder.tvAgentTelemetry.visibility = View.VISIBLE
                holder.tvAgentTelemetry.text = msg.telemetry
            } else {
                holder.tvAgentTelemetry.visibility = View.GONE
            }
        }
    }

    override fun getItemCount(): Int = messages.size

    fun addMessage(message: ChatMessage) {
        messages.add(message)
        notifyItemInserted(messages.size - 1)
    }
}

