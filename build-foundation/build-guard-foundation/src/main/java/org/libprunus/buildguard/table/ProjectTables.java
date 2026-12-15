package org.libprunus.buildguard.table;

public interface ProjectTables {

    <T> T require(TableRole role, Class<T> tableType);
}
