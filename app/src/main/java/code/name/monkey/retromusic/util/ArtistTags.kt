package code.name.monkey.retromusic.util

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.wav.WavTag

private fun String.splitArtistNames() =
    trimEnd('\u0000').split(';').map { it.trim() }.filter { it.isNotEmpty() }

internal fun Tag.artistNames(): List<String> {
    val names = getAll(FieldKey.ARTIST).flatMap { it.splitArtistNames() }
    // WAV readers can prefer an empty ID3 chunk over populated INFO fields.
    return if (this is WavTag && names.isEmpty()) infoTag.artistNames() else names
}
