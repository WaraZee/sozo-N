import json
import subprocess
import unittest
from unittest import mock

from maneki_timer import (
    ACCEPTED,
    GREETING,
    LED_PIN,
    READY_MESSAGE,
    SAMPLE_RATE,
    WAKE_WORDS,
    WHISKER_PINS,
    alarm_ringing,
    make_recognizer,
    run_timer,
)


class FakeStream:
    def __init__(self, chunks=()):
        self.chunks = list(chunks)

    def read(self, size):
        return self.chunks.pop(0) if self.chunks else b""


class FakeMic:
    def __init__(self, chunks=()):
        self.stdout = FakeStream(chunks)
        self.terminated = False

    def terminate(self):
        self.terminated = True

    def wait(self):
        return 0


class FakePhone:
    """ringing: 読み上げを何回したあとからアラームが鳴っているか（None なら鳴らない）"""

    host = "u0@phone"

    def __init__(self, ringing_after=None, speak_fails=False):
        self.mic = None
        self.commands = []
        self.ringing_after = ringing_after
        self.speak_fails = speak_fails

    def ask_ringing(self, args, **kwargs):
        """maneki_timer の subprocess.run の代わり。アラームの印を確かめる ssh だけが来る"""
        if self.mic is not None and not self.mic.terminated:
            raise AssertionError("microphone must stop before asking the phone")
        if args[-2:] != [self.host, "[ -f ~/maneki/ringing ]"]:
            raise AssertionError("unexpected command: %r" % args)
        ringing = self.ringing_after is not None and len(self.commands) >= self.ringing_after
        return subprocess.CompletedProcess(args, 0 if ringing else 1, b"", b"")

    def run(self, command, timeout):
        if not self.mic.terminated:
            raise AssertionError("microphone must stop before speaking")
        self.commands.append(command)
        if self.speak_fails:
            return subprocess.CompletedProcess([], 124, b"", b"")
        return subprocess.CompletedProcess([], 0, b"", b"")


class FakeRecognizer:
    """AcceptWaveform に渡された音をそのまま聞き取り結果にする"""

    def __init__(self):
        self.text = ""

    def AcceptWaveform(self, data):
        self.text = data.decode("utf-8")
        return True

    def Result(self):
        return json.dumps({"text": self.text}, ensure_ascii=False)

    def FinalResult(self):
        return self.Result()

    def Reset(self):
        self.text = ""


def speak(text):
    return "timeout 25 termux-tts-speak '%s'" % text


def run_with_voice(phone, *mic_chunks):
    """mic_chunks[i] は i 番目に開いたマイクから聞こえる言葉のリスト"""
    mics = iter([FakeMic([w.encode("utf-8") for w in chunks]) for chunks in mic_chunks]
                + [FakeMic() for _ in range(5)])

    def mic_factory():
        phone.mic = next(mics)
        return phone.mic

    gpio = FakeGPIO()
    with mock.patch("builtins.print"),             mock.patch("maneki_timer.subprocess.run", side_effect=phone.ask_ringing):
        run_timer(gpio, phone, FakeRecognizer(), FakeRecognizer(), mic_factory)
    return gpio


class FakeGPIO:
    LOW = 0
    HIGH = 1

    def __init__(self):
        self.outputs = []

    def output(self, pin, value):
        self.outputs.append((pin, value))


class TimerStartupTest(unittest.TestCase):
    def test_importable_and_announces_after_stopping_mic_then_cleans_up(self):
        first_mic = FakeMic()
        listening_mic = FakeMic()
        mics = iter((first_mic, listening_mic))
        phone = FakePhone()
        phone.mic = first_mic
        gpio = FakeGPIO()

        with mock.patch("builtins.print"),                 mock.patch("maneki_timer.subprocess.run", side_effect=phone.ask_ringing):
            run_timer(gpio, phone, None, None, lambda: next(mics))

        self.assertEqual(phone.commands, ["timeout 25 termux-tts-speak '%s'" % READY_MESSAGE])
        self.assertTrue(first_mic.terminated)
        self.assertTrue(listening_mic.terminated)
        self.assertEqual(
            gpio.outputs,
            [(LED_PIN, gpio.LOW)] + [(pin, gpio.LOW) for pin in WHISKER_PINS],
        )

    def test_recognizer_factory_receives_sample_rate_and_restricted_grammar(self):
        calls = []

        def factory(model, sample_rate, grammar):
            calls.append((model, sample_rate, json.loads(grammar)))
            return object()

        model = object()
        recognizer = make_recognizer(model, WAKE_WORDS, factory)

        self.assertIsNotNone(recognizer)
        self.assertEqual(calls, [(model, SAMPLE_RATE, WAKE_WORDS + ["[unk]"])])



class AlarmPriorityTest(unittest.TestCase):
    """居眠りアラーム中はスマホの読み上げを取り合わないよう、タイマーは話さない（2026-12-04 に固まった）"""

    def test_sets_timer_when_no_alarm(self):
        phone = FakePhone()
        gpio = run_with_voice(phone, [], ["招き猫"], ["三十"])

        self.assertEqual(phone.commands,
                         [speak(READY_MESSAGE), speak(GREETING), speak(ACCEPTED % "30分")])
        self.assertIn((LED_PIN, gpio.HIGH), gpio.outputs)

    def test_ignores_wake_word_while_alarm_rings(self):
        phone = FakePhone(ringing_after=1)  # 起動の読み上げのあとから鳴っている
        gpio = run_with_voice(phone, [], ["招き猫"])

        self.assertEqual(phone.commands, [speak(READY_MESSAGE)])
        self.assertNotIn((LED_PIN, gpio.HIGH), gpio.outputs)

    def test_does_not_set_timer_when_alarm_starts_after_greeting(self):
        phone = FakePhone(ringing_after=2)  # あいさつのあとに鳴り始めた
        gpio = run_with_voice(phone, [], ["招き猫"], ["三十"])

        self.assertEqual(phone.commands, [speak(READY_MESSAGE), speak(GREETING)])
        self.assertNotIn((LED_PIN, gpio.HIGH), gpio.outputs)

    def test_phone_not_answering_counts_as_no_alarm(self):
        phone = FakePhone()

        def no_answer(args, **kwargs):
            raise subprocess.TimeoutExpired(args, kwargs.get("timeout"))

        with mock.patch("maneki_timer.subprocess.run", side_effect=no_answer):
            self.assertFalse(alarm_ringing(phone))

    def test_keeps_running_when_speaking_fails(self):
        phone = FakePhone(speak_fails=True)
        gpio = run_with_voice(phone, [], ["招き猫"])  # 例外を出さずに最後まで動く

        self.assertEqual(phone.commands, [speak(READY_MESSAGE), speak(GREETING)])
        self.assertNotIn((LED_PIN, gpio.HIGH), gpio.outputs)


if __name__ == "__main__":
    unittest.main()
