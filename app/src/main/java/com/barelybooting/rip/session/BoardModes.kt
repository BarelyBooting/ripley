package com.barelybooting.rip.session

import com.barelybooting.rip.protocol.BoardSeen

/** The choices after "Check this board", in the order shown, with what each is like. */
enum class BoardMode(val graphics: GraphicsMode, val label: String, val about: String) {
    RIP_154(GraphicsMode.RIP_154, "RIP 1.54", "Drawn pictures, with buttons you can tap. Shows ANSI too."),
    RIP_20(GraphicsMode.RIP_20, "RIP 2.0", "Newer RIP with more colors. Support is incomplete."),
    RIP_20X(GraphicsMode.RIP_20X, "RIP 2.0 with extras", "RIP 2.0 plus unofficial additions. Few boards use them."),
    SIXEL(GraphicsMode.SIXEL, "ANSI with Sixel pictures", "Color text with pictures in it."),
    UTF_8(GraphicsMode.ANSI_ONLY, "ANSI with UTF-8 text", "Color text with accents and modern symbols."),
    ANSI(GraphicsMode.ANSI_ONLY, "Classic ANSI", "Color text and block art, as most boards have."),
    ;

    fun found(seen: BoardSeen): Boolean = when (this) {
        RIP_154 -> seen.rip
        RIP_20 -> seen.ripTwo
        RIP_20X -> false // nothing a board sends before login tells
        SIXEL -> seen.sixel
        UTF_8 -> seen.text == BoardSeen.Text.UTF_8
        ANSI -> seen.text != BoardSeen.Text.UTF_8 && (seen.color || seen.text == BoardSeen.Text.CLASSIC)
    }

    /** The text encoding that goes with this choice. [now] stays when the board gave no clue. */
    fun charset(seen: BoardSeen, now: Charset): Charset = when {
        this == UTF_8 -> Charset.UTF_8
        this == ANSI -> Charset.CP437
        seen.text == BoardSeen.Text.UTF_8 -> Charset.UTF_8
        seen.text == BoardSeen.Text.CLASSIC -> Charset.CP437
        else -> now
    }

    companion object {
        /**
         * The choice made for the user. RIP 1.54 also when only ANSI was seen: it shows ANSI just as well, and many
         * boards ask about RIP only after login, when "Classic ANSI" would have turned it off.
         */
        fun best(seen: BoardSeen): BoardMode = when {
            seen.ripTwo -> RIP_20
            seen.rip -> RIP_154
            seen.sixel -> SIXEL
            seen.text == BoardSeen.Text.UTF_8 -> UTF_8
            else -> RIP_154
        }

        /** The choice that stands for the form's settings. */
        fun of(graphics: GraphicsMode, charset: Charset): BoardMode =
            if (graphics == GraphicsMode.ANSI_ONLY && charset == Charset.UTF_8) UTF_8 else entries.last { it.graphics == graphics }

        fun summary(seen: BoardSeen): String {
            val parts = listOfNotNull(
                if (seen.ripTwo) "RIP 2.0 graphics" else "RIP graphics".takeIf { seen.rip },
                "Sixel pictures".takeIf { seen.sixel },
                "ANSI color".takeIf { seen.color },
                "UTF-8 text".takeIf { seen.text == BoardSeen.Text.UTF_8 },
                "classic BBS characters".takeIf { seen.text == BoardSeen.Text.CLASSIC },
            )
            return if (parts.isEmpty()) "This board answers. Only plain text was seen." else "This board answers. Seen: ${parts.joinToString(", ")}."
        }
    }
}
