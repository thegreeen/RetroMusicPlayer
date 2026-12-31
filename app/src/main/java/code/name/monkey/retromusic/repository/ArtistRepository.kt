/*
 * Copyright (c) 2019 Hemanth Savarala.
 *
 * Licensed under the GNU General Public License v3
 *
 * This is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by
 *  the Free Software Foundation either version 3 of the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 */

package code.name.monkey.retromusic.repository

import android.provider.MediaStore.Audio.AudioColumns
import code.name.monkey.retromusic.ALBUM_ARTIST
import code.name.monkey.retromusic.helper.SortOrder
import code.name.monkey.retromusic.model.Album
import code.name.monkey.retromusic.model.Artist
import code.name.monkey.retromusic.model.Song
import code.name.monkey.retromusic.util.ArtistSeparator
import code.name.monkey.retromusic.util.PreferenceUtil
import java.text.Collator
import java.util.UUID

interface ArtistRepository {
    fun artists(): List<Artist>

    fun artists(albums: List<Album>, albumArtistsOnly: Boolean): List<Artist>

    fun albumArtists(): List<Artist>

    fun albumArtists(query: String): List<Artist>

    fun artists(query: String): List<Artist>

    fun artist(artistId: Long): Artist

    fun albumArtist(artistName: String): Artist
}

class RealArtistRepository(
    private val songRepository: RealSongRepository,
    private val albumRepository: RealAlbumRepository
) : ArtistRepository {

    private fun getSongLoaderSortOrder(): String {
        return PreferenceUtil.artistSortOrder + ", " +
                PreferenceUtil.artistAlbumSortOrder + ", " +
                PreferenceUtil.artistSongSortOrder
    }

    override fun artist(artistId: Long): Artist {
        if (artistId == Artist.VARIOUS_ARTISTS_ID) {
            // Get Various Artists
            val songs = songRepository.songs(
                songRepository.makeSongCursor(
                    null,
                    null,
                    getSongLoaderSortOrder()
                )
            )
            val albums = albumRepository.splitIntoAlbums(songs)
                .filter { it.albumArtist == Artist.VARIOUS_ARTISTS_DISPLAY_NAME }
            return Artist(Artist.VARIOUS_ARTISTS_ID, albums)
        }

        if (!PreferenceUtil.multiArtistLibrary) {
            val songs = songRepository.songs(
                songRepository.makeSongCursor(
                    AudioColumns.ARTIST_ID + "=?",
                    arrayOf(artistId.toString()),
                    getSongLoaderSortOrder()
                )
            )
            return Artist(artistId, albumRepository.splitIntoAlbums(songs))
        }
        val songs = songRepository.songs(songRepository.makeSongCursor(null, null, getSongLoaderSortOrder()))
        // Links from songs still carry the MediaStore ID of the whole credit.
        val (name, matching) = songsForCredit(songs, artistId, songRepository.creditLookup()) ?: return Artist.empty
        return Artist(artistId, albumRepository.splitIntoAlbums(matching), creditName = name)
    }

    override fun albumArtist(artistName: String): Artist {
        if (artistName == Artist.VARIOUS_ARTISTS_DISPLAY_NAME) {
            // Get Various Artists
            val songs = songRepository.songs(
                songRepository.makeSongCursor(
                    null,
                    null,
                    getSongLoaderSortOrder()
                )
            )
            val albums = albumRepository.splitIntoAlbums(songs)
                .filter { it.albumArtist == Artist.VARIOUS_ARTISTS_DISPLAY_NAME }
            return Artist(Artist.VARIOUS_ARTISTS_ID, albums, true)
        }

        val songs = songRepository.songs(
            songRepository.makeSongCursor(
                "album_artist" + "=?",
                arrayOf(artistName),
                getSongLoaderSortOrder()
            )
        )
        return Artist(artistName, albumRepository.splitIntoAlbums(songs), true)
    }

    override fun artists(): List<Artist> {
        val songs = songRepository.songs(
            songRepository.makeSongCursor(
                null, null,
                getSongLoaderSortOrder()
            )
        )
        val artists = splitIntoArtists(albumRepository.splitIntoAlbums(songs))
        return sortArtists(artists)
    }

    override fun artists(albums: List<Album>, albumArtistsOnly: Boolean): List<Artist> {
        val artists = if (albumArtistsOnly) {
            splitIntoAlbumArtists(albums)
        } else {
            splitIntoArtists(albums)
        }
        return sortArtists(artists)
    }

    override fun albumArtists(): List<Artist> {
        val songs = songRepository.songs(
            songRepository.makeSongCursor(
                null,
                null,
                "lower($ALBUM_ARTIST)" +
                        if (PreferenceUtil.artistSortOrder == SortOrder.ArtistSortOrder.ARTIST_A_Z) "" else " DESC"
            )
        )
        val artists = splitIntoAlbumArtists(albumRepository.splitIntoAlbums(songs))
        return sortArtists(artists)
    }

    override fun albumArtists(query: String): List<Artist> {
        val songs = songRepository.songs(
            songRepository.makeSongCursor(
                "album_artist" + " LIKE ?",
                arrayOf("%$query%"),
                getSongLoaderSortOrder()
            )
        )
        val artists = splitIntoAlbumArtists(albumRepository.splitIntoAlbums(songs))
        return sortArtists(artists)
    }

    override fun artists(query: String): List<Artist> {
        if (PreferenceUtil.multiArtistLibrary) {
            val albums = albumRepository.splitIntoAlbums(songRepository.songs(query))
            return sortArtists(splitIntoArtists(albums).filter { it.name.contains(query, ignoreCase = true) })
        }
        val songs = songRepository.songs(
            songRepository.makeSongCursor(
                AudioColumns.ARTIST + " LIKE ?",
                arrayOf("%$query%"),
                getSongLoaderSortOrder()
            )
        )
        val artists = splitIntoArtists(albumRepository.splitIntoAlbums(songs))
        return sortArtists(artists)
    }

    private fun splitIntoAlbumArtists(albums: List<Album>): List<Artist> {
        return albums.groupBy { it.albumArtist }
            .filter {
                !it.key.isNullOrEmpty()
            }
            .map {
                val currentAlbums = it.value
                if (currentAlbums.isNotEmpty()) {
                    if (currentAlbums[0].albumArtist == Artist.VARIOUS_ARTISTS_DISPLAY_NAME) {
                        Artist(Artist.VARIOUS_ARTISTS_ID, currentAlbums, true)
                    } else {
                        Artist(currentAlbums[0].artistId, currentAlbums, true)
                    }
                } else {
                    Artist.empty
                }
            }
    }


    fun splitIntoArtists(albums: List<Album>): List<Artist> {
        val lookup = if (PreferenceUtil.multiArtistLibrary) songRepository.creditLookup() else null
        return groupArtists(albums, lookup)
    }

    private fun sortArtists(artists: List<Artist>): List<Artist> {
        val collator = Collator.getInstance()
        return when (PreferenceUtil.artistSortOrder) {
            SortOrder.ArtistSortOrder.ARTIST_A_Z -> {
                artists.sortedWith { a1, a2 -> collator.compare(a1.name, a2.name) }
            }
            SortOrder.ArtistSortOrder.ARTIST_Z_A -> {
                artists.sortedWith { a1, a2 -> collator.compare(a2.name, a1.name) }
            }
            else -> artists
        }
    }
}

// Guest-only artists have no MediaStore ID. Keep their stable IDs outside its positive range.
private fun creditId(name: String): Long =
    UUID.nameUUIDFromBytes(name.lowercase().toByteArray()).mostSignificantBits or Long.MIN_VALUE

internal fun songsForCredit(
    songs: List<Song>,
    artistId: Long,
    creditNames: (Song) -> String
): Pair<String, List<Song>>? {
    val credits = mutableMapOf<String, List<String>>()
    fun names(song: Song): List<String> {
        val raw = creditNames(song)
        return credits.getOrPut(raw) { ArtistSeparator.credits(raw) }
    }

    val direct = songs.firstOrNull { it.artistId == artistId }
    val name = when {
        direct != null -> names(direct).first()
        artistId < -2 -> songs.asSequence().distinctBy(creditNames)
            .flatMap { names(it) }.firstOrNull { creditId(it) == artistId }
        else -> null
    } ?: return null
    return name to songs.filter { song -> names(song).any { it.equals(name, ignoreCase = true) } }
}

internal fun groupArtists(albums: List<Album>, creditNames: ((Song) -> String)?): List<Artist> {
    if (creditNames == null) return albums.groupBy { it.artistId }.map { Artist(it.key, it.value) }


    val byArtist = linkedMapOf<String, MutableList<Album>>()
    val names = mutableMapOf<String, String>()
    val ids = mutableMapOf<String, Long>()
    val credits = mutableMapOf<String, List<String>>()
    for (album in albums) {
        val tracks = linkedMapOf<String, MutableList<Song>>()
        for (song in album.songs) {
            val raw = creditNames(song)
            val artists = credits.getOrPut(raw) { ArtistSeparator.credits(raw) }
            for (name in artists) {
                val key = name.lowercase()
                names.getOrPut(key) { name }
                if (artists.size == 1) ids[key] = song.artistId
                tracks.getOrPut(key) { mutableListOf() }.add(song)
            }
        }
        for ((key, songs) in tracks) {
            byArtist.getOrPut(key) { mutableListOf() }.add(Album(album.id, songs))
        }
    }
    return byArtist.map { (key, albums) ->
        Artist(ids[key] ?: creditId(key), albums, creditName = names.getValue(key))
    }
}
