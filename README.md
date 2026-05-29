# KenyaEMR AI OpenMRS Module

This module packages the AI chart assistant backend as an OpenMRS OMOD for production deployments.

## Build

```sh
mvn clean install -DskipTests
```

The OMOD is produced under:

```text
omod/target/kenyaemrai-0.1.0-SNAPSHOT.omod
```

## REST endpoints

When installed in OpenMRS:

```text
GET  /openmrs/ws/rest/v1/kenyaemr-ai/api/ai/health
POST /openmrs/ws/rest/v1/kenyaemr-ai/api/ai/chat
```

Set the ESM config to:

```json
{
  "@enyaencha/esm-ai-chart-assistant-app": {
    "apiBaseUrl": "/openmrs/ws/rest/v1/kenyaemr-ai"
  }
}
```

## Local development

The Node service in `kenyaemr-ai-orchestrator` remains useful for rapid knowledge development. The OMOD is the production deployment path.
