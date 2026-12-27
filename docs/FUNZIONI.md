# Amadeus Android · registro delle funzioni

Il ramo Android online usa Gemini, il riconoscimento vocale Android e il motore vocale Android oppure ONNX. La modalità locale completa richiede ancora un backend locale. La presenza di una voce nel menu non certifica il funzionamento su un dispositivo fisico.

## Dati e aggiornamenti

La vecchia Prova 3 usa com.amadeus.kurisu.online.preview3 e una firma temporanea. Mantenerla installata finché i dati necessari non sono stati salvati. Le build di prova restano interne ai test. L'unico artefatto installabile previsto è **amadeus-aggiornamento** con Amadeus.apk.

### Configurazione iniziale della firma

1. Recuperare l'APK originale e il keystore che lo ha firmato. Conservare il keystore e le credenziali in un backup privato indipendente dal progetto. Evitare allegati in chat, log e commit. Con gli Android SDK Build Tools leggere pacchetto e versionCode con `aapt dump badging originale.apk` e impronta SHA-256 con `apksigner verify --print-certs originale.apk`. Un APK da solo non consente di firmare un aggiornamento.
2. Verificare anche la compatibilità dello schema dati, del nome del database e degli alias Android Keystore con l'app installata. Provare la migrazione su dati di test prima di usare dati reali.
3. Nelle impostazioni GitHub del repository, in Secrets and variables → Actions, inserire come Secrets AMADEUS_KEYSTORE_BASE64 (file codificato in Base64), AMADEUS_STORE_PASSWORD, AMADEUS_KEY_PASSWORD e AMADEUS_KEY_ALIAS. Limitare l'accesso in scrittura ai workflow a persone fidate.
4. In Variables impostare AMADEUS_CERT_SHA256 (64 cifre esadecimali senza separatori, lette dal certificato dell'APK originale) e AMADEUS_VERSION_BASE (valore positivo fino a 9 cifre, almeno pari al versionCode installato, predefinito 1000). Il workflow aggiunge il numero progressivo della compilazione. Non abbassare la base. Impostare per ultima AMADEUS_APP_ID, identica al pacchetto verificato. Sono gestiti com.amadeus.kurisu.online e com.amadeus.kurisu.online.debug. Per altri ID adeguare prima anche le scorciatoie.
5. Avviare il workflow su main. La firma parte dopo entrambi i job di test. Non installare unsigned-internal. Se Android non propone Aggiorna, interrompere e controllare identità e firma. In assenza della chiave originale serve una migrazione concordata. Non disinstallare per aggirare un errore di firma.

### Riferimenti Antigravity da confrontare

- Dashboard con avatar centrale, diagnostica, chat, chiamata, selezione audio, allegati e microfono.
- Menu Note e routine in due colonne, cronologia con ricerca, trascrizione, esportazione JSON, rinomina ed eliminazione.
- Impostazioni con aggiornamento della lista modelli. Per ora l’elenco è statico. Il modello predefinito è gemini-3.5-flash-lite. Il secondo tentativo per 429/503 richiede un modello di riserva diverso. I valori personalizzati hanno priorità.

- Lo schema Room resta alla versione 5. Nel repository non è stato trovato uno schema 6 con cui verificare la compatibilità. Prima di introdurre un'altra versione recuperare lo schema originario e provare la migrazione su copie con dati sintetici. Non usare migrazioni distruttive.
- Se la chiave manca con un database presente o la decifratura fallisce, l'app interrompe l'apertura. Sbloccare il telefono e riprovare. Non cancellare i dati, non disinstallare e non rigenerare la chiave.
- Nel menu della cronologia, **Backup e ripristino** crea un archivio cifrato con password di almeno 12 caratteri. Usare una frase lunga e unica. Conservare password e file separatamente. Il limite di 8 MiB si applica al JSON interno. La copia viene riletta dopo la scrittura.
- La copia contiene sessioni, messaggi, note rapide, lista della spesa, impegni e memorie. Include nome, profilo, città, nomi dei modelli Gemini principale e di riserva, nome della voce Android, tono e velocità se salvati. Sono esclusi credenziali, chiavi, rubriche, dossier, voci ONNX, allegati, suonerie, timer e sveglie. I dati eventualmente digitati nelle chat restano nel backup.
- Il ripristino richiede che tutte e sei le tabelle di destinazione siano vuote. Le righe vengono importate in una transazione. Le preferenze si recuperano in un secondo passaggio rispettando quelle già presenti. Dopo il ripristino riaprire l'app e salvare di nuovo gli impegni per riattivare le chiamate.
- **Esporta chat** produce JSON leggibile, inadatto a un ripristino completo. Proteggere anche le copie VCF.
- Prima di aggiornare controllare identificativo dell'app, versione e impronta SHA-256 del certificato. Gli APK debug di runner diversi possono avere firme differenti. In tal caso conservare l'installazione esistente e ricompilare con la chiave originale. Non caricare chiavi o backup nel repository.

## Prove di accettazione su Android

| Area | Prova | Risultato atteso |
| --- | --- | --- |
| Archivio | Su installazione di prova creare una chat, una nota e un impegno. Salvare la copia e importarla su una seconda installazione vuota. Ripetere con password errata e destinazione non vuota. | Dati presenti solo dopo importazione valida. Nessuna sovrascrittura. |
| Cronologia | Aprire CHAT o scegliere una sessione dal menu. Cercare una parola interna, copiare e modificare una risposta, riascoltare e rigenerare da un messaggio utente. | Nuovo turno senza ripetere i comandi. Contesto limitato agli ultimi 24 messaggi. |
| Voce | Provare Rivedi e invia e Solo audio con il microfono della dashboard. | La prima modalità inserisce la trascrizione nel campo multilinea. La seconda invia subito. Le chiamate in diretta mantengono il proprio flusso. |
| Lettura locale | Chiedere “Che impegni ho domani?”, “Leggi le mie note”, “Cosa devo ancora comprare?”. | I comandi riconosciuti leggono i dati locali senza inserirli nella cronologia del modello. |
| Agenda | Creare un impegno senza chiamata. Provare una data impossibile. | Calendario interno, nessun editor esterno. Data impossibile respinta. |
| Sveglie e timer | Programmare dal pannello, revocare il permesso, riprovare, annullare, riavviare. | Notifica sonora gestita dal sistema, arrestabile eliminandola. Nessuna falsa conferma. Dopo il riavvio restano gli orari futuri, senza etichette personali. |
| Amadeus Calling | Abilitare notifiche, sveglie precise e, dove disponibile, schermo intero. Provare la simulazione a schermo spento e durante una telefonata reale. | Chiamata simulata oppure notifica apribile. Verificare suoneria, rinvio e limiti del produttore. |
| Routine | Configurare città e Non disturbare. Provare Buongiorno e Buonanotte, rifiutare prima il cloud e poi la proposta sul profilo. | Nessun invio serale senza scelta esplicita, nessuna modifica automatica del profilo. |
| Allegati | Aprire Allega file o Condividi con un PDF, TXT, PNG, JPEG o WebP fino a 6 MiB. Provare anche Annulla. | Invio a Gemini solo dopo conferma, esclusi cronologia e profilo. Risposta temporanea senza esecuzione di comandi. |
| Rubrica | Creare e modificare un contatto di prova, esportarlo e aprire il VCF. | Il gestore contatti conferma le modifiche. Supporto SIM e liste dipendente dal dispositivo. |

## Regole di manutenzione

Per ogni modifica aggiornare questa tabella e aggiungere test per le regressioni. Eseguire i test di unità e la compilazione debug. Distinguere le prove automatiche da quelle svolte fisicamente. Restano da verificare su hardware reale la gestione delle interruzioni, il risparmio energetico, le autorizzazioni e il ripristino SQLCipher.
