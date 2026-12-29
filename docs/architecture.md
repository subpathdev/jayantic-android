# Architecture

```mermaid
flowchart LR
    ui["phone/<br/>screens, services"] --> voice["voice/<br/>VoiceTurn"]
    car["car/<br/>screens"] --> call
    ui --> call["call/<br/>CallMachine, CallSession"]
    ui --> auth["auth/<br/>Auth"]
    voice -->|ports| remote["remote/<br/>gateway adapters"]
    voice -->|ports| device["device/<br/>microphone, playback"]
    call -->|ports| remote
    call -->|ports| device
    auth -->|ports| remote
```

`voice/`, `call/` and `auth/` are the domain: they know nothing about Android or HTTP and are tested against fakes in virtual time.

## The two modes

```mermaid
flowchart LR
    ask["Ask"] --> stt["speech to text"] --> llm["model"] --> tts["text to speech"]
    startcall["Call"] <-->|"one WebSocket"| service["call service"]
```

They share one microphone, so only one records at a time. The car screen offers only **Call**.

## A call is a telecom call

```mermaid
flowchart LR
    car["car screen / phone"] --> service["CallService<br/>(phoneCall, microphone)"]
    service --> telecom["device/TelecomCalls<br/>Core-Telecom"]
    telecom <--> android["Android telecom<br/>in-call view, routing, hang-up, mute"]
    service --> runner["call/ CallRunner"]
```
