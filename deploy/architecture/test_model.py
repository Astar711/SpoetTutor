"""Regression tests for failures that an ordinary happy-path build cannot demonstrate."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import model


class ModelTest(unittest.TestCase):
    def test_deleting_dependency_is_not_silently_accepted(self):
        modules, expected = model.coordinates()
        graph = dict(model.diagrams())["system/modules.mmd"][2]
        sample = next(line for line in graph.splitlines() if " --> " in line)
        shortened = graph.replace(sample + "\n", "")
        with self.assertRaisesRegex(ValueError, "dependencies: missing"):
            model.same("dependencies", expected, model.module_edges(shortened, modules))

    def test_unmodelled_edge_syntax_cannot_bypass_the_parser(self):
        graph = 'flowchart TD\napp["app"]\ntrade["trade"]\napp -.-> trade'
        with self.assertRaisesRegex(ValueError, "invalid or duplicate"):
            model.module_edges(graph, {"app", "trade"})

    def test_cannot_reopen_terminal_order(self):
        graph = "stateDiagram-v2\n[*] --> PENDING\nPENDING --> CLOSED\nCLOSED --> [*]"
        matrix = ["PENDING PENDING deny", "PENDING CLOSED allow", "CLOSED PENDING deny", "CLOSED CLOSED deny"]
        with patch.object(model, "java", return_value="\n".join(matrix)):
            modules = {"trade": Path("trade"), "common": Path("common")}
            model.check_order(graph, modules)
            with self.assertRaisesRegex(ValueError, "CLOSED.*PENDING"):
                model.check_order(graph + "\nCLOSED --> PENDING", modules)

    def test_missing_evidence_is_detected(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(model, "MODEL", Path(tmp)):
            Path(tmp, "broken.mmd").write_text(
                "%% title Test\n%% note Note\n%% evidence MissingEvidence.java\nflowchart TD\n A --> B\n",
                encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "missing source"):
                list(model.diagrams())
