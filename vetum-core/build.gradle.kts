plugins {
    id("me.champeau.jmh") version "0.7.4"
}

description = "Framework-agnostic changeset model, field policies and hashing"

jmh {
    warmupIterations = 2
    iterations = 3
    fork = 1
    warmup = "1s"
    timeOnIteration = "1s"
    benchmarkMode = listOf("avgt")
    timeUnit = "ns"
    resultFormat = "JSON"
}
