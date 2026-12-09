GO ?= go
VERSION ?= $(shell git describe --tags --exact-match --match 'v[0-9]*' HEAD 2>/dev/null || printf dev)

MAC_STUDIO_JDK := /Applications/Android Studio.app/Contents/jbr/Contents/Home
MAC_ANDROID_SDK := $(HOME)/Library/Android/sdk

ifeq ($(shell test -x "$(MAC_STUDIO_JDK)/bin/java" && printf yes),yes)
JAVA_HOME ?= $(MAC_STUDIO_JDK)
export JAVA_HOME
endif

ifeq ($(shell test -d "$(MAC_ANDROID_SDK)" && printf yes),yes)
ANDROID_HOME ?= $(MAC_ANDROID_SDK)
export ANDROID_HOME
endif

.PHONY: all cli app test test-android

all: cli app

cli:
	CGO_ENABLED=0 $(GO) build -trimpath -ldflags "-X main.version=$(VERSION)" -o bin/setrelay ./cmd/setrelay

app:
	./gradlew :android:app:assembleDebug

test:
	$(GO) test -race ./...
	$(GO) vet ./...

test-android:
	./gradlew :android:app:lintDebug :android:app:connectedDebugAndroidTest
