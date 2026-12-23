package dev.blazelight.p4oc.ui.components.chat

import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part

internal fun MessageWithParts.hasVisibleUserText(): Boolean =
    message is Message.User && parts.any { part ->
        (part is Part.Text && !part.synthetic && !part.ignored && part.text.isNotBlank()) ||
            part is Part.File
    }
