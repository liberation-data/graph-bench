package bench

import org.drivine.connection.ConnectionProvider
import org.drivine.connection.DatabaseType
import org.drivine.connection.FalkorDbConnectionProvider
import org.drivine.connection.JdbcConnectionProvider
import org.drivine.connection.Neo4jConnectionProvider
import org.drivine.manager.NonTransactionalPersistenceManager
import org.drivine.manager.StatelessGraphObjectManager
import org.drivine.mapper.Neo4jObjectMapper
import org.drivine.mapper.SubtypeRegistry
import org.drivine.query.QuerySpecification
import org.drivine.query.SqlStatement

/** The name of the graph on FalkorDB, and of the property graph and its tables on Oracle, and of the tables on Postgres. */
const val GRAPH = "bench"

/**
 * The graph the search workloads' chunks are kept in, apart from the bench graph, as Guide keeps them in a graph of a
 * few thousand nodes: what a search on a SQL store reads is the label's rows, and there they are among few others. Neo4j
 * has one database, so there the chunks are only a label apart.
 */
const val SEARCH_GRAPH = "guide"

/** One database, and Drivine's managers over it. */
class Engine(val name: String, val type: DatabaseType, val provider: ConnectionProvider) : AutoCloseable {

    private val registry = SubtypeRegistry()
    val pm = NonTransactionalPersistenceManager(provider, name, type, registry)
    val gom = StatelessGraphObjectManager(pm, Neo4jObjectMapper.instance, registry)

    /**
     * Whether this is a SQL store, Oracle or Postgres. Drivine compiles each Cypher statement to SQL for it, so every engine
     * is given the same Cypher; SQL written by hand is run as it is, through [sqlQuery].
     */
    val sql: Boolean get() = !type.speaksCypher

    /** Whether the SQL is Postgres's, which keeps a graph in Oracle's tables and reads it with joins, not SQL/PGQ. */
    val postgres: Boolean get() = type == DatabaseType.POSTGRES

    fun execute(statement: String, parameters: Map<String, Any?> = emptyMap()) =
        pm.execute(QuerySpecification.withStatement(statement).bind(parameters))

    fun query(statement: String, parameters: Map<String, Any?> = emptyMap()): List<Any> =
        pm.query(QuerySpecification.withStatement(statement).bind(parameters))

    /**
     * The rows [statement], SQL written by hand, gives on a SQL store: run by Drivine as it is, as a [SqlStatement], where
     * a statement given as a text is taken for Cypher and compiled. On Drivine's own connections, so a call costs what one of
     * the Cypher it compiles does, but for the compiling.
     */
    fun sqlQuery(statement: String, parameters: Map<String, Any?> = emptyMap()): List<Any> {
        check(sql) { "$name runs Cypher, not SQL" }
        return pm.query(QuerySpecification.withStatement(SqlStatement(statement)).bind(parameters))
    }

    override fun close() = provider.end()

    companion object {
        private fun env(name: String, default: String) = System.getenv(name) ?: default

        fun open(name: String, graph: String = GRAPH): Engine = when (name) {
            "neo4j" -> Engine(
                name, DatabaseType.NEO4J,
                Neo4jConnectionProvider(
                    name = name, type = DatabaseType.NEO4J,
                    host = env("BENCH_NEO4J_HOST", "localhost"), port = env("BENCH_NEO4J_PORT", "17687").toInt(),
                    user = "neo4j", password = env("BENCH_NEO4J_PASSWORD", "benchbench"), database = null, config = emptyMap(),
                ),
            )
            "falkordb" -> Engine(
                name, DatabaseType.FALKORDB,
                FalkorDbConnectionProvider(
                    name = name, host = env("BENCH_FALKORDB_HOST", "localhost"), port = env("BENCH_FALKORDB_PORT", "16379").toInt(),
                    password = null, graphName = graph,
                ),
            )
            "oracle" -> Engine(
                name, DatabaseType.ORACLE,
                JdbcConnectionProvider.pooled(
                    name, DatabaseType.ORACLE,
                    JdbcConnectionProvider.oracleUrl(env("BENCH_ORACLE_HOST", "localhost"), env("BENCH_ORACLE_PORT", "11521").toInt(), "FREEPDB1"),
                    "bench", env("BENCH_ORACLE_PASSWORD", "bench"),
                    graphName = graph,
                ),
            )
            "postgres" -> Engine(
                name, DatabaseType.POSTGRES,
                JdbcConnectionProvider.pooled(
                    name, DatabaseType.POSTGRES,
                    JdbcConnectionProvider.postgresUrl(env("BENCH_POSTGRES_HOST", "localhost"), env("BENCH_POSTGRES_PORT", "15432").toInt(), "bench"),
                    "bench", env("BENCH_POSTGRES_PASSWORD", "bench"),
                    graphName = graph,
                ),
            )
            else -> error("No engine '$name': neo4j, falkordb, oracle or postgres")
        }
    }
}
