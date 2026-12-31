# Launcher Cerato

Launcher horizontal para centrais Android, desenvolvido para a York K1000 com Android 15. A dashboard local reúne o player do Spotify, o veículo em texto, manutenção, distância diária, clima e atalhos. Os serviços Android em Java cuidam do GPS, mídia e janelas flutuantes. A dashboard usa HTML, CSS e JavaScript empacotados no APK.

## Compilar e instalar

Com JDK 17, Android SDK Platform 35 e Build Tools 34 instalados, configure o caminho do SDK no Android Studio ou em ANDROID_HOME. Na raiz, execute:

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

O fluxo Android no GitHub Actions também gera o artefato LauncherCerato-debug. A chave de debug é para testes. Para distribuir atualizações à loja, use uma chave de release estável.

## Primeiro uso na central

1. Instale o Waze ou Google Maps e faça login no Spotify instalado na central.
2. Na engrenagem da dashboard, abra **Inicialização**. Conceda localização precisa para o registro de viagens e notificações para os alertas de óleo. O serviço mostra uma notificação durante o registro. O interruptor permite encerrá-lo.
3. Em **Música**, permita o acesso às notificações e inicie uma faixa no Spotify. O Cerato consulta a sessão de mídia do Spotify para exibir título, artista, capa disponível e controles. Aleatório e repetir dependem das ações oferecidas pelo player.
4. Em **Navegação**, escolha o navegador e conceda **Exibir sobre outros apps**. O **Acesso de uso** é opcional e permite fechar os cartões automaticamente quando o Android informa a saída do navegador. Se a central não fornece esses eventos, use **Sair do modo** no painel ou na notificação. A opção **Só mapa** abre o navegador sem cartões.
5. Toque no cartão **Troca de óleo**. Informe a leitura atual do odômetro, a leitura da última troca, o km previsto da próxima e a antecedência do aviso em quilômetros inteiros. O ponto pode separar os milhares, como em 141.253. O cartão mostra quanto do intervalo já foi rodado, de 0% na troca até 100% no vencimento. Para uma nova troca, use **Registrar nova troca**. Para corrigir a atual, use **Salvar quilometragens**.
6. O atalho **Maps** ou o botão principal de navegação abre o navegador com um degradê contínuo por trás dos cartões. Por padrão, os cartões ficam à direita no Google Maps e à esquerda no Waze. Em **Configurações → Navegação**, escolha um lado para cada navegador. O degradê e a aba **Mostrar** acompanham essa escolha. **Esconder** recolhe a camada, **Mostrar** restaura os cartões, **Cerato** e **Sair do modo** fecham a sobreposição e voltam à dashboard. Para iniciar diretamente no navegador, selecione a preferência em **Inicialização**. A retomada ao ligar a ignição depende do firmware e da seleção de tela inicial padrão.

## Dados e integração

O GPS atualiza o odômetro estimado e as distâncias enquanto o serviço recebe posições válidas. A contagem descarta saltos e evita ligar por uma linha os pontos antes e depois de longas lacunas. O histórico SQLite armazena distâncias por viagem e data local. Uma viagem atravessando meia-noite tem sua distância repartida entre os dias. O cartão **Hoje** abre o histórico mensal. O banco fica na área privada do aplicativo. Desinstalar ou limpar os dados apaga os registros.

O cartão de clima usa a API de previsão Open-Meteo, com coordenadas arredondadas e cache local. A temperatura representa o clima da região. A página de clima mostra o horário da última leitura. A consulta de endereço usa o geocodificador disponível no sistema. Para exploração comercial na loja, confira as condições do provedor e configure um plano comercial compatível antes da distribuição. [Open-Meteo](https://open-meteo.com/en/pricing)

O Waze e o Maps desenham a rota e seus próprios limites de velocidade. O launcher mostra a velocidade estimada pelo GPS. O limite da via na referência visual depende de uma fonte de dados licenciada e não é simulado na dashboard.

## Validação no veículo

Com o carro estacionado, confira leitura das capas e comandos do Spotify, autorização de sobreposição, acesso aos controles do mapa e a prioridade da câmera de ré. Teste também a retomada após suspensão/ignição e compare o registro do GPS com o odômetro em um trajeto conhecido. Os atalhos de volume atuam sobre o canal de música do Android. Algumas centrais controlam o amplificador separadamente.

Fontes Barlow Semi Condensed e ícones Lucide acompanham suas licenças em app/src/main/assets.


## Atualizações pelo GitHub

Na central, abra **Configurações → Inicialização → Verificar atualizações**. O app consulta a versão publicada na branch updates, baixa o pacote quando há uma versão mais recente e confere o identificador, a versão e a assinatura. O Cerato envia o APK por uma sessão do instalador do Android, que pede confirmação e verifica a assinatura. Em caso de recusa, o app informa o motivo identificado. Na primeira vez, o Android pode pedir autorização para instalar pela fonte Cerato.

Para publicar uma atualização, aumente o versionCode, compile com a mesma chave usada nas instalações que serão atualizadas e publique o arquivo LauncherCerato-<versionCode>.apk e o latest.json na branch updates no mesmo commit. O manifesto usa versionCode, versionName e size (em bytes). Mantenha os nomes dos APKs existentes imutáveis. O artefato de teste é assinado com a chave usada no primeiro APK fornecido pela nuvem. Preserve essa chave fora do GitHub. Se um APK veio de outra compilação com uma chave diferente, o Android exige um pacote assinado com aquela chave para preservar os dados.

## Som na central

Os avisos de manutenção, viagem e navegação do Cerato usam canais silenciosos. Em **Configurações → Música**, há atalhos para o som da central e as notificações do navegador selecionado. Para manter as instruções faladas do Waze, ajuste a voz dentro do Waze. O Android, o Spotify e o firmware decidem se um som de outro app reduz o volume da música ou interrompe a reprodução.

## Destinos favoritos

Casa, Trabalho e Outros endereços ficam entre o botão de navegação e os atalhos da dashboard. Toque em um destino vazio para cadastrá-lo. Use **Configurações → Navegação → Editar endereços** para alterar ou remover um endereço. Os endereços ficam na central. Ao tocar num destino cadastrado, o Cerato envia o endereço ao Waze ou Google Maps selecionado nas configurações.

Em **Outros endereços**, use **Adicionar endereço** para salvar locais com nome e endereço. Toque no nome para abrir uma rota ou em **Editar** para alterar ou remover o local. Um endereço já salvo como Oficina aparece nessa lista.

## Google Maps offline

O Google Maps é selecionado na primeira abertura da versão 1.2.2. Você pode escolher o Waze novamente em **Configurações → Navegação**. Para baixar um mapa, vá em **Configurações → Navegação → Mapas offline → Como baixar** e siga as instruções no Google Maps. Baixe com internet uma área que cubra todo o percurso. A navegação de carro na área baixada funciona offline. Trânsito em tempo real e rotas alternativas dependem de internet. [Ajuda do Google Maps](https://support.google.com/maps/answer/6291838?hl=pt-BR)

## Tela inicial da central

Na dashboard, toque em **Usar como tela inicial** e confirme **Cerato** no seletor do Android. O mesmo ajuste fica em **Configurações → Inicialização**. Se o firmware da central oferecer seu próprio seletor, procure **Aplicativos padrão → Tela inicial**. O botão Home da central deve voltar ao launcher selecionado. O atalho **YouTube** abre a versão normal ou para TV instalada. Na ausência das duas, abre o site em um navegador disponível.

## Movimento da interface

A dashboard dá retorno visual ao toque e anima trocas de faixa e a entrada das telas internas. No navegador, **Esconder** e **Mostrar** deslocam os cartões na direção da borda escolhida e dissolvem o degradê. Em **Configurações → Inicialização → Movimento**, escolha **Reduzido** para usar as transições instantâneas. O app também respeita a desativação de animações do Android.

## Mapa offline da dashboard

No cartão de GPS, toque em **Configurar mapa**. Em **Região do mapa**, escolha Vale do Paranhana, Três Coroas, Igrejinha ou Taquara e toque em **Baixar mapa**. O Cerato salva as ruas e os rios da região na central para usar sem internet.

Se você já tem `sul-latest.osm.pbf`, escolha o recorte e toque em **Importar arquivo**. A opção **Procurar em Downloads** também fica em **Outras opções**. Em centrais sem seletor de arquivos, o Android pode solicitar **Acesso a todos os arquivos** para o Cerato abrir Downloads. **Importar arquivo** também aceita arquivos de outras pastas quando há um seletor compatível.

Em **Outras opções**, **Baixar e importar Sul** busca o arquivo da Geofabrik pelo próprio Cerato e guarda o recorte escolhido. Se o arquivo já estiver acessível em Downloads ou tiver sido baixado pelo Cerato, o app pode reaproveitá-lo. O arquivo Sul é grande e a importação pode demorar. [Geofabrik](https://download.geofabrik.de/south-america/brazil/)

Durante o download, **Ver progresso** no cartão mostra a etapa, os dados recebidos e o tempo decorrido. Com o tamanho informado pelo servidor, também aparecem a porcentagem e, após as primeiras leituras, uma estimativa de duração.

A seta fica em uma posição fixa e aponta para cima. As ruas se movem e giram conforme a direção do veículo pelo GPS. O mapa aproxima em baixa velocidade e abre a visão na estrada, usando a velocidade do GPS. O cartão avisa se o sinal cair ou se o carro sair da área salva. Ao tocar no mapa, o Cerato abre o Waze ou o Google Maps, conforme a preferência. Os mapas baixados dentro do Google Maps ficam disponíveis para a navegação offline do próprio Google Maps. [Ajuda do Google Maps](https://support.google.com/maps/answer/6291838?hl=pt-BR)

Em **Configurações → Tema**, escolha Spotify à esquerda, Spotify à direita, **Grifinória**, **Horizonte**, **Navegação** ou **Cinema**. No Horizonte, o mapa panorâmico fica atrás dos dois docks de Spotify e atalhos. **Abrir Waze** abre o Waze sem alterar o navegador preferido. No tema Navegação, o mapa offline ocupa a tela inteira com cartões sobre um degradê lateral, o player maior e o menu original (início, navegador, música, aplicativos, brilho e configurações). Os controles Esconder, Cerato e Sair do modo continuam disponíveis na sobreposição do Waze e do Google Maps, não na dashboard Navegação. O GPS nativo funciona sem 4G; a última posição conhecida serve apenas como referência visual durante a busca de satélites, não para contabilizar viagens ou alertar radares. O tema Grifinória mantém os controles do Spotify e usa uma vassoura para indicar a posição no mapa. O ícone de navegação no rodapé abre o navegador escolhido. Em **Configurações → Navegação → Diagnóstico do GPS**, consulte o estado do sinal, a precisão e o tempo até a primeira posição útil. A contagem de satélites aparece quando a central disponibiliza esse dado.

Dados cartográficos © colaboradores do OpenStreetMap, licenciados sob a ODbL. [OpenStreetMap e licença](https://www.openstreetmap.org/copyright)


## Alertas offline de radar

O Cerato inclui os registros ativos de radares fixos do pacote RS do Pardal `dados-2026-12-27`. Quando o GPS e o mapa offline identificam uma aproximação pela via, o cartão de clima mostra o radar e a distância. Depois da passagem, volta a exibir o clima. O limite aparece quando cadastrado. O alerta funciona em todos os temas e usa o recorte offline selecionado. [Pacote Pardal RS](https://github.com/murkiriel/pardal/releases/tag/dados-2026-12-27)

Dados Pardal e © colaboradores do OpenStreetMap, distribuídos sob a ODbL 1.0. O recorte usado pelo app está em `app/src/main/assets/pardal/` com a licença original do pacote e a lista de fontes. A base pode ter pontos sem limite ou sentido cadastrado. [Licença ODbL](https://opendatacommons.org/licenses/odbl/1-0/)


## Cinema — YouTube

No tema Cinema, toque em Fonte → YouTube para colar o link oficial de um vídeo ou playlist do YouTube, ou compartilhe esse link do aplicativo YouTube para Cerato. A escolha de playlist independe do GPS; para ver vídeo, confirme que o veículo está estacionado. O player oficial é aberto em uma WebView isolada, sem acesso aos comandos da dashboard. Não depende de sensor de freio de mão. O GPS precisa estar ativo e confirmar a imobilidade; se houver movimento, perda de precisão ou saída da tela, o vídeo é interrompido. O funcionamento do player depende da internet, da autorização de incorporação do vídeo e do WebView da central. O aplicativo não baixa vídeos nem altera publicidade ou controles do YouTube.

Use **Fonte → Arquivo local** para vídeos da multimídia ou pendrive (quando o Android os disponibiliza no seletor). O arquivo escolhido é reproduzido pelo player nativo, sem necessidade de 4G; formatos dependem do dispositivo. Se o seletor não estiver disponível, compartilhe um vídeo a partir do gerenciador de arquivos para Cerato. A autorização é de leitura apenas do arquivo selecionado. Se o arquivo foi removido ou o pendrive desconectado, selecione novamente. A regra de segurança de vídeo estacionado permanece também para arquivos locais.
