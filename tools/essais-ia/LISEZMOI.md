# Essais de l'assistant IA

Trois programmes pour vérifier l'assistant sans réseau ni clé d'API.

| Fichier | Rôle |
|---|---|
| `faux_serveur.py` | Imite Ollama, l'API de Claude et une API compatible OpenAI sur le port 18080. Clé attendue : `bonne-cle`. |
| `EssaiClients.java` | 25 vérifications des trois clients : liste des modèles, réponse en continu, erreurs, arrêt en cours de génération. |
| `EssaiBibliotheque.java` | Garde-fous : les sources de `exemples/` ne doivent rien signaler, les fonctions inventées doivent l'être. `-v` affiche les extraits joints. |

Depuis le dossier du studio, après `./build.sh` :

```sh
python3 tools/essais-ia/faux_serveur.py &
javac -d /tmp/essais -cp out/gxstudio.jar tools/essais-ia/*.java
java -cp out/gxstudio.jar:/tmp/essais EssaiClients
java -cp out/gxstudio.jar:/tmp/essais EssaiBibliotheque exemples
kill %1
```

Le faux serveur reproduit le format publié des trois protocoles. Il ne remplace pas un essai avec le vrai service : un changement de leur côté ne se verra qu'en conditions réelles.
