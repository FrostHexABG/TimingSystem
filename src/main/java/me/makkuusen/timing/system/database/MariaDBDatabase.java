package me.makkuusen.timing.system.database;

public class MariaDBDatabase extends MySQLDatabase {
    @Override
    public boolean initialize() {
        return openPool(true);
    }
}
