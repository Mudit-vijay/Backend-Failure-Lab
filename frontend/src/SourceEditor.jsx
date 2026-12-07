import CodeMirror from '@uiw/react-codemirror';
import { java } from '@codemirror/lang-java';
import { oneDark } from '@codemirror/theme-one-dark';

const extensions = [java()];

export default function SourceEditor({ value, editable, onChange, label }) {
  return <CodeMirror value={value} height="100%" theme={oneDark} extensions={extensions}
    editable={editable} readOnly={!editable} onChange={onChange} aria-label={label}
    basicSetup={{ foldGutter: true, highlightActiveLine: editable, autocompletion: editable }} />;
}
