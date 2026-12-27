package com.universalmedialibrary.data.midi

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.universalmedialibrary.BuildConfig

/**
 * Room database for MIDI files, tracks, and soundfonts
 */
@Database(
    entities = [
        MidiFile::class,
        MidiTrackInfo::class,
        Soundfont::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(MidiTypeConverters::class)
abstract class MidiDatabase : RoomDatabase() {
    abstract fun midiDao(): MidiDao
    
    companion object {
        @Volatile
        private var INSTANCE: MidiDatabase? = null
        
        fun getInstance(context: Context): MidiDatabase {
            return INSTANCE ?: synchronized(this) {
                val builder = Room.databaseBuilder(
                    context.applicationContext,
                    MidiDatabase::class.java,
                    "midi_database"
                )
                val instance = configureBuilder(builder, BuildConfig.DEBUG).build()
                INSTANCE = instance
                instance
            }
        }

        internal fun configureBuilder(
            builder: RoomDatabase.Builder<MidiDatabase>,
            isDebug: Boolean
        ): RoomDatabase.Builder<MidiDatabase> {
            if (isDebug) {
                builder.fallbackToDestructiveMigration()
            }
            return builder
        }
    }
}

/**
 * Type converters for Room database
 */
class MidiTypeConverters {
    @androidx.room.TypeConverter
    fun fromSoundfontFormat(format: SoundfontFormat): String {
        return format.name
    }
    
    @androidx.room.TypeConverter
    fun toSoundfontFormat(formatString: String): SoundfontFormat {
        return try {
            SoundfontFormat.valueOf(formatString)
        } catch (e: IllegalArgumentException) {
            SoundfontFormat.SF2 // Default fallback
        }
    }
}
