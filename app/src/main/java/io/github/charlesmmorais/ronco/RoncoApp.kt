package io.github.charlesmmorais.ronco

import android.app.Application
import io.github.charlesmmorais.ronco.ai.MechanicSession
import io.github.charlesmmorais.ronco.data.DtcDatabase
import io.github.charlesmmorais.ronco.data.RoncoDb
import io.github.charlesmmorais.ronco.data.SecretStore
import io.github.charlesmmorais.ronco.data.Settings
import io.github.charlesmmorais.ronco.session.SessionManager

/** Injeção de dependências manual: um container por processo. */
class RoncoApp : Application() {
    lateinit var settings: Settings; private set
    lateinit var secrets: SecretStore; private set
    lateinit var db: RoncoDb; private set
    lateinit var dtcDb: DtcDatabase; private set
    lateinit var session: SessionManager; private set
    lateinit var mechanic: MechanicSession; private set
    /** Pergunta enviada de outra tela (ex.: "explicar este código"), consumida pela tela do mecânico. */
    var mechanicQuestion: String? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        secrets = SecretStore(this)
        db = RoncoDb.create(this)
        dtcDb = DtcDatabase(this)
        session = SessionManager(this, settings, db, dtcDb)
        mechanic = MechanicSession(settings, secrets, session, dtcDb, db)
    }
}
