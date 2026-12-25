package com.tencent.mm.ui.conversation.recycler

import android.view.View
import android.view.ViewGroup

class ConversationRecyclerView : ViewGroup() {
    init { addView(View()) }
    val headerViewsCount get() = childCount
    var firstVisiblePosition = 2
        private set
    fun addHeaderView(view: View) = addView(view)
    fun setSelectionWithOffset(position: Int) { firstVisiblePosition = position }
}
