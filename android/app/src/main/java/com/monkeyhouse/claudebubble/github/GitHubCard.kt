package com.monkeyhouse.claudebubble.github

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.monkeyhouse.claudebubble.send.ConnectCard
import com.monkeyhouse.claudebubble.send.SetupLinks
import com.monkeyhouse.claudebubble.intro.DIM
import com.monkeyhouse.claudebubble.intro.INK
import com.monkeyhouse.claudebubble.intro.label
import com.monkeyhouse.claudebubble.send.keySteps

/**
 * Send to GitHub: repo, pull request number and token (ConnectCard has the rest). A card of its own under the
 * Bubble card in the GitHub test app, and one of the two choices on the shareable build's setup card. Built
 * in code so the live app's layout is untouched; GitHubShots and SetupShots render it.
 */
@SuppressLint("ViewConstructor")
class GitHubCard(context: Context, inside: Boolean = false) : ConnectCard(context, TITLE, INTRO, inside) {
    companion object {
        const val TITLE = "Send to GitHub"
        const val INTRO = "Shots go to a private GitHub repo, and a comment is added to the pull request."
        const val NOT_CHECKED = ConnectCard.NOT_CHECKED
        const val TOKEN_SAVED = "Saved. Paste a new token to replace it."
    }

    val repo: TextInputEditText = field("Repo (owner/name)", TEXT).second
    val pr: TextInputEditText = field("Pull request number", InputType.TYPE_CLASS_NUMBER).second

    /** How to make the token, beside its field: only in the setup by hand. */
    private val help = LinearLayout(context).apply { orientation = VERTICAL }
    private val make = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        text = "Make a token\u00A0↗"
        setTextColor(INK)
        setOnClickListener {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SetupLinks.gitHubKey(typed()?.owner)))) }
                .onFailure { result.text = "This phone has no browser to open the page." }
        }
    }

    init {
        finishForm("GitHub token", TOKEN_SAVED, help.takeIf { inside })
        if (inside) {
            showHelp()
            repo.doAfterTextChanged { showHelp(); help.visibility = VISIBLE }
        }
    }

    private fun typed() = Repo.parse(repo.text.toString())

    /** The steps name the repo as soon as it is typed. */
    private fun showHelp() {
        help.removeAllViews()
        help.addView(keySteps(context, typed()?.name, "token", "Come back here and paste it below.", "paste it"))
        help.addView(label(context, "It goes here, never in a chat.", 14.5f, DIM), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) })
        help.addView(make, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) })
    }

    /** Fill the fields from what is saved. */
    fun show(repoText: String, prText: String, tokenSaved: Boolean, sentence: String) {
        repo.setText(repoText)
        pr.setText(prText)
        showSaved(tokenSaved, sentence)
        helpUnlessConnected(sentence)
    }

    override fun checked(hasSecret: Boolean, sentence: String, secretSaved: Boolean) {
        helpUnlessConnected(sentence)
        super.checked(hasSecret, sentence, secretSaved)
    }

    /** Once it works the steps are only in the way. They come back when a check fails or the repo is changed. */
    private fun helpUnlessConnected(sentence: String) {
        help.visibility = if (sentence.startsWith("Connected.")) GONE else VISIBLE
    }
}
