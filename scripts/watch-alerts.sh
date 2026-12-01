#!/bin/bash
# Mostra os alertas publicados no canal interno, em tempo real.
docker exec -it kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:29092 --topic fraud.alerts.v1 --from-beginning
