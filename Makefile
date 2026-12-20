.PHONY: build test install kafka-up kafka-down

build:
	./gradlew build

test:
	./gradlew test

install:
	./gradlew installDist

kafka-up:
	docker compose up -d

kafka-down:
	docker compose down -v
