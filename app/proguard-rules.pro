# App-specific R8 rules. Compose, Room, Coil and DataStore ship their own consumer rules.
# Room resolves the generated database implementation by class name through reflection.
-keep class * extends androidx.room.RoomDatabase
