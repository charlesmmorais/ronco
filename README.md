# Ronco — mecânico de bolso OBD2 para Android

O Ronco transforma um adaptador ELM327 Bluetooth num mecânico de bolso. Ele lê os códigos de falha e explica cada um em português: gravidade, se dá para seguir rodando e causas prováveis. Também mostra o motor ao vivo, calcula o consumo real com etanol e gasolina, aprende o comportamento normal do seu carro e gera um relatório PDF para levar à oficina. O mecânico IA (Claude) consulta o carro antes de responder.

**Versão 0.1 (MVP):** completa para o Toyota Yaris XL 1.3 2019/2020 e um perfil genérico para qualquer carro OBD2. Outras marcas entram como novos perfis de veículo, sem mexer no núcleo.

<p>
<img src="docs/telas/02_painel.jpg" width="200">
<img src="docs/telas/04_diagnostico.jpg" width="200">
<img src="docs/telas/06_mecanico.jpg" width="200">
<img src="docs/telas/10_modo_direcao.jpg" width="200">
</p>

*Capturas do app real, rodando contra o simulador embutido; os dados são fictícios.*

## O que já faz

- **Conexão:** Bluetooth clássico (SPP) com ELM327, inclusive clones v1.5/v2.1, e detecção de protocolo (CAN 11/29 bit e protocolos antigos).
- **Painel ao vivo:** descobre os PIDs suportados; mostra rotação, velocidade, temperatura, bateria, correções de combustível, sondas, MAF/MAP e PIDs estendidos.
- **Diagnóstico:** códigos confirmados, pendentes e permanentes; freeze frame; monitores de prontidão; VIN. Base offline com 112 códigos em português e notas da Toyota.
- **Apagar códigos:** com confirmação. É a única escrita na ECU; todo o resto é somente leitura.
- **Mecânico IA:** Claude com 6 ferramentas de leitura do carro. Sem chave ou sem internet, responde pelo modo offline.
- **Consumo flex:** instantâneo e por viagem, com registro de abastecimento e a conta de “etanol ou gasolina?” feita com o consumo medido do próprio carro.
- **Alertas:** regras de segurança (superaquecimento, carga da bateria, mistura pobre/rica, válvula termostática, CVT) e uma linha de base aprendida do carro. Os alertas são falados em pt-BR.
- **Relatório PDF** para a oficina e **modo direção** (tela simplificada acima de 5 km/h).
- **Laboratório de PIDs:** PIDs personalizados com fórmula (estilo Torque) e teste ao vivo. Só aceita os serviços de leitura 01, 02, 09, 21 e 22.
- **Simulador:** um Yaris fictício com P0171, P0420 e P0128, para usar sem o carro.

## Como rodar

Requisitos: Android Studio (Ladybug ou mais novo) com JDK 17+ e Android SDK 35. O celular precisa de Android 8.0 ou mais recente.

```bash
./gradlew :obd-core:test          # 16 testes do núcleo (protocolo, decodificadores, consumo, simulador)
./gradlew :app:testDebugUnitTest  # percorre o app no simulador e grava as telas em app/build/outputs/roborazzi
./gradlew :app:assembleDebug      # gera app/build/outputs/apk/debug/app-debug.apk
```

Ou abra a pasta no Android Studio e rode no celular.

### Primeiro uso no carro

1. Encaixe o adaptador na tomada OBD2 (embaixo do painel, lado do motorista) e ligue a ignição.
2. Pareie o adaptador nas configurações de Bluetooth do Android (PIN 1234 ou 0000).
3. No Ronco: **Ajustes → Escolher adaptador pareado**, depois **Conectar** no Painel.
4. Para o mecânico IA, cadastre sua chave da API da Anthropic em **Ajustes**. Ela fica cifrada no Android Keystore.

Se algo falhar, **Ajustes → Log do adaptador** mostra cada comando e resposta trocados com o ELM327.

## Estrutura

```
obd-core/   Kotlin puro (sem Android), testado na JVM
  Elm327.kt          sessão ELM327: init, protocolos, cabeçalhos, ISO-TP, erros
  ObdClient.kt       API: PIDs, códigos (03/07/0A), apagar (04), freeze frame, monitores, VIN
  Pids.kt Dtc.kt Monitors.kt Formula.kt   decodificadores e fórmulas de PIDs personalizados
  VehicleProfile.kt  perfis (Toyota Yaris 1.3, genérico): ponto de extensão para outras marcas
  Fuel.kt            estequiometria flex (gasolina E30 × etanol hidratado), viagens, etanol ou gasolina
  Insights.kt        regras de alerta + linha de base (Welford)
  SimulatedElm.kt    ELM327 falso de um Yaris
app/        Android (Kotlin, Jetpack Compose, Room, OkHttp)
  session/SessionManager.kt   dono da conexão: leitura em ciclo, viagens, alertas, linha de base
  ai/                         cliente da API e mecânico com tool use + modo offline
  bt/                         transporte Bluetooth SPP
  data/                       Room, preferências, Keystore, base de códigos
  report/                     relatório PDF
  ui/                         telas
```

### Como adicionar uma marca

Implemente `VehicleProfile` em `obd-core` (protocolo preferido, cilindrada, PIDs estendidos, notas de códigos, contexto para a IA e pontuação por VIN) e registre-o em `VehicleProfiles.all`. Antes de virar perfil, os PIDs estendidos podem ser testados no Laboratório do app.

## Segurança

O app só lê dados. Pedidos de escrita, rotinas e reprogramação (serviços 2E, 31, 34, 36…) são recusados no núcleo, e um teste automatizado garante isso. Apagar códigos exige confirmação. Não use o celular dirigindo: o modo direção e os alertas por voz existem para isso.

O PID do fluido do CVT (`7E1 · 2182 · A-40`) é **experimental**. Valide-o com o motor frio: o valor deve ficar perto da temperatura ambiente.

Este app não substitui a avaliação de um mecânico.
